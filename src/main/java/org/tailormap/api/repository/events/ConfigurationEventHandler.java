/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.springframework.data.rest.core.annotation.HandleBeforeCreate;
import org.springframework.data.rest.core.annotation.HandleBeforeSave;
import org.springframework.data.rest.core.annotation.RepositoryEventHandler;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.CatalogUnavailableException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.Entry;
import org.tailormap.api.persistence.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@RepositoryEventHandler
@Component
public class ConfigurationEventHandler {
  /** How long to wait for the catalogue to be built after startup, as for the admin CRS controller. */
  private static final Duration CATALOG_WAIT_TIMEOUT = Duration.ofSeconds(30);

  private final CoordinateReferenceSystemCatalog catalog;

  private final JsonMapper jsonMapper;

  public ConfigurationEventHandler(CoordinateReferenceSystemCatalog catalog, JsonMapper jsonMapper) {
    this.catalog = catalog;
    this.jsonMapper = jsonMapper;
  }

  @HandleBeforeCreate
  @HandleBeforeSave
  public void handleBeforeCreateOrSave(Configuration configuration) {
    if (Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS.equals(configuration.getKey())) {
      configuration.setJsonValue(validateSelectedCoordinateReferenceSystems(configuration.getJsonValue()));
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
    return result;
  }
}
