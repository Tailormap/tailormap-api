/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.data.rest.core.annotation.HandleBeforeCreate;
import org.springframework.data.rest.core.annotation.HandleBeforeDelete;
import org.springframework.data.rest.core.annotation.HandleBeforeSave;
import org.springframework.data.rest.core.annotation.RepositoryEventHandler;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.CatalogUnavailableException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.Entry;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@RepositoryEventHandler
@Component
public class ConfigurationEventHandler {
  /** How long to wait for the catalogue to be built after startup, as for the admin CRS controller. */
  private static final Duration CATALOG_WAIT_TIMEOUT = Duration.ofSeconds(30);

  /** The admin always offers this CRS in the settings of components, also when it is not selected. */
  private static final String COMPONENTS_FIXED_CRS = "EPSG:4326";

  private final CoordinateReferenceSystemCatalog catalog;

  private final ConfigurationRepository configurationRepository;

  private final ApplicationRepository applicationRepository;

  private final JsonMapper jsonMapper;

  public ConfigurationEventHandler(
      CoordinateReferenceSystemCatalog catalog,
      ConfigurationRepository configurationRepository,
      ApplicationRepository applicationRepository,
      JsonMapper jsonMapper) {
    this.catalog = catalog;
    this.configurationRepository = configurationRepository;
    this.applicationRepository = applicationRepository;
    this.jsonMapper = jsonMapper;
  }

  @HandleBeforeCreate
  @HandleBeforeSave
  public void handleBeforeCreateOrSave(Configuration configuration) {
    if (Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS.equals(configuration.getKey())) {
      configuration.setJsonValue(validateSelectedCoordinateReferenceSystems(configuration.getJsonValue()));
    }
  }

  @HandleBeforeDelete
  public void handleBeforeDelete(Configuration configuration) {
    if (Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS.equals(configuration.getKey())) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "The selected coordinate reference systems can't be deleted");
    }
  }

  /**
   * Check that the selected CRSes are a non-empty array of distinct CRSes from the catalogue, and replace each entry
   * with the catalogue entry, so only the {@code code} of an entry is used.
   */
  private JsonNode validateSelectedCoordinateReferenceSystems(JsonNode value) {
    if (value == null || !value.isArray() || value.isEmpty()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "The selected coordinate reference systems must be a non-empty array");
    }
    ArrayNode result = jsonMapper.createArrayNode();
    Set<String> codes = new HashSet<>();
    for (JsonNode crs : value) {
      JsonNode code = crs.get("code");
      if (code == null || !code.isString()) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Each selected coordinate reference system must have a code");
      }
      Entry entry;
      try {
        entry = catalog.get(code.asString(), CATALOG_WAIT_TIMEOUT)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Unknown coordinate reference system: " + code.asString()));
      } catch (CatalogUnavailableException e) {
        throw e.toResponseStatusException();
      }
      if (!codes.add(entry.code())) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Duplicate coordinate reference system: " + entry.code());
      }
      result.add(jsonMapper.valueToTree(entry.toCrsInfo()));
    }
    checkRemovedNotInUse(codes);
    return result;
  }

  /**
   * Check that no CRS is removed from the selection while an application uses it. A CRS that is used but was not
   * selected before is allowed, otherwise the selection could not be changed at all.
   */
  private void checkRemovedNotInUse(Set<String> newCodes) {
    Set<String> removedCodes = new HashSet<>();
    configurationRepository
        .findJsonValueByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS)
        .ifPresent(stored ->
            stored.forEach(crs -> removedCodes.add(crs.path("code").asString(""))));
    removedCodes.removeAll(newCodes);
    if (removedCodes.isEmpty()) {
      return;
    }

    List<Application> applications = applicationRepository.findAll();
    for (String code : removedCodes) {
      List<String> usedBy = applications.stream()
          .filter(application -> getUsedCrsCodes(application).contains(code))
          .map(Application::getName)
          .toList();
      if (!usedBy.isEmpty()) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST,
            "Coordinate reference system %s can't be removed, it is used by: %s"
                .formatted(code, String.join(", ", usedBy)));
      }
    }
  }

  /**
   * Get the CRS of an application and the CRSes in the settings of its mouse coordinates and coordinate link
   * components, also when these are disabled.
   */
  private Set<String> getUsedCrsCodes(Application application) {
    Set<String> codes = new HashSet<>();
    application.getComponents().forEach(component -> {
      String listProperty =
          switch (component.getType()) {
            case "MOUSE_COORDINATES" -> "displays";
            case "COORDINATE_LINK_WINDOW" -> "urls";
            default -> null;
          };
      if (listProperty != null) {
        JsonNode config = jsonMapper.valueToTree(component.getConfig());
        config.path(listProperty)
            .forEach(item -> codes.add(item.path("projection").asString("")));
      }
    });
    codes.remove(COMPONENTS_FIXED_CRS);
    codes.add(application.getCrs());
    return codes;
  }
}
