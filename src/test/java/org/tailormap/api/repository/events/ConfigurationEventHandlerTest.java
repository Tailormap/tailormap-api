/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.CrsType;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.Entry;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.persistence.json.Bounds;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import org.tailormap.api.viewer.model.Component;
import org.tailormap.api.viewer.model.ComponentConfig;
import tools.jackson.databind.json.JsonMapper;

class ConfigurationEventHandlerTest {
  private static final Map<String, Entry> CATALOG = Map.of(
      "EPSG:28992",
      new Entry(
          "EPSG:28992",
          "Amersfoort / RD New",
          CrsType.PROJECTED,
          "m",
          "Netherlands",
          new Bounds().minx(635.0).miny(306595.0).maxx(284300.0).maxy(636982.0),
          true),
      "EPSG:4326",
      new Entry("EPSG:4326", "WGS 84", CrsType.GEOGRAPHIC, "°", "World", null, true));

  private final JsonMapper jsonMapper = new JsonMapper();

  private final ConfigurationRepository configurationRepository = mock(ConfigurationRepository.class);

  private final ApplicationRepository applicationRepository = mock(ApplicationRepository.class);

  private ConfigurationEventHandler handler;

  @BeforeEach
  void setUp() throws Exception {
    CoordinateReferenceSystemCatalog catalog = mock(CoordinateReferenceSystemCatalog.class);
    when(catalog.get(anyString(), any()))
        .thenAnswer(invocation -> Optional.ofNullable(
            CATALOG.get(invocation.<String>getArgument(0).toUpperCase(Locale.ROOT))));
    handler = new ConfigurationEventHandler(catalog, configurationRepository, applicationRepository, jsonMapper);
  }

  private Configuration selectedCrses(String json) {
    Configuration configuration = new Configuration();
    configuration.setKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS);
    configuration.setJsonValue(json == null ? null : jsonMapper.readTree(json));
    return configuration;
  }

  private void assertBadRequest(Configuration configuration) {
    ResponseStatusException e =
        assertThrows(ResponseStatusException.class, () -> handler.handleBeforeCreateOrSave(configuration));
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
  }

  @Test
  void should_replace_entries_with_catalog_entries() {
    Configuration configuration = selectedCrses(
        "[{\"code\":\"epsg:28992\",\"name\":\"wrong\",\"unit\":\"ft\"},{\"code\":\"EPSG:4326\"}]");
    handler.handleBeforeCreateOrSave(configuration);
    assertEquals(jsonMapper.readTree("""
[{"code":"EPSG:28992","name":"Amersfoort / RD New","type":"projected","unit":"m",
"areaOfUse":"Netherlands","bounds":{"minx":635.0,"miny":306595.0,"maxx":284300.0,"maxy":636982.0},"hasDatumShift":true},
{"code":"EPSG:4326","name":"WGS 84","type":"geographic","unit":"°","areaOfUse":"World","bounds":null,"hasDatumShift":true}]
"""), configuration.getJsonValue());
  }

  @Test
  void should_reject_empty_or_non_array_value() {
    assertBadRequest(selectedCrses(null));
    assertBadRequest(selectedCrses("[]"));
    assertBadRequest(selectedCrses("{\"code\":\"EPSG:28992\"}"));
  }

  @Test
  void should_reject_entry_without_code() {
    assertBadRequest(selectedCrses("[{\"name\":\"Amersfoort / RD New\"}]"));
    assertBadRequest(selectedCrses("[\"EPSG:28992\"]"));
  }

  @Test
  void should_reject_unknown_code() {
    assertBadRequest(selectedCrses("[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:99999\"}]"));
  }

  @Test
  void should_reject_duplicate_code() {
    assertBadRequest(selectedCrses("[{\"code\":\"EPSG:28992\"},{\"code\":\"epsg:28992\"}]"));
  }

  private void setStored(String json, Application... applications) {
    when(configurationRepository.findJsonValueByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS))
        .thenReturn(Optional.of(jsonMapper.readTree(json)));
    when(applicationRepository.findAll()).thenReturn(List.of(applications));
  }

  private static Application application(String crs, Component... components) {
    return new Application().setName("test").setCrs(crs).setComponents(List.of(components));
  }

  private static Component component(String type, String listProperty, String projection) {
    return new Component()
        .type(type)
        .config(new ComponentConfig()
            .enabled(false)
            .putAdditionalProperty(listProperty, List.of(Map.of("id", "1", "projection", projection))));
  }

  @Test
  void should_reject_removing_crs_of_application() {
    setStored("[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:4326\"}]", application("EPSG:28992"));
    assertBadRequest(selectedCrses("[{\"code\":\"EPSG:4326\"}]"));
  }

  @Test
  void should_reject_removing_crs_used_by_component() {
    String stored = "[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:4326\"}]";
    setStored(stored, application("EPSG:4326", component("MOUSE_COORDINATES", "displays", "EPSG:28992")));
    assertBadRequest(selectedCrses("[{\"code\":\"EPSG:4326\"}]"));
    setStored(stored, application("EPSG:4326", component("COORDINATE_LINK_WINDOW", "urls", "EPSG:28992")));
    assertBadRequest(selectedCrses("[{\"code\":\"EPSG:4326\"}]"));
  }

  @Test
  void should_allow_removing_crs_that_is_not_used() {
    // Components always offer EPSG:4326, so it can be removed
    setStored(
        "[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:4326\"}]",
        application("EPSG:28992", component("COORDINATE_LINK_WINDOW", "urls", "EPSG:4326")));
    Configuration configuration = selectedCrses("[{\"code\":\"EPSG:28992\"}]");
    handler.handleBeforeCreateOrSave(configuration);
    assertEquals(1, configuration.getJsonValue().size());
  }

  @Test
  void should_allow_change_when_used_crs_was_not_selected_before() {
    setStored("[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:4326\"}]", application("EPSG:3857"));
    Configuration configuration = selectedCrses("[{\"code\":\"EPSG:28992\"}]");
    handler.handleBeforeCreateOrSave(configuration);
    assertEquals(1, configuration.getJsonValue().size());
  }

  @Test
  void should_only_reject_deleting_selected_crses() {
    Configuration selectedCrses = selectedCrses("[{\"code\":\"EPSG:28992\"}]");
    ResponseStatusException e =
        assertThrows(ResponseStatusException.class, () -> handler.handleBeforeDelete(selectedCrses));
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());

    Configuration other = new Configuration();
    other.setKey("test");
    assertDoesNotThrow(() -> handler.handleBeforeDelete(other));
  }

  @Test
  void should_not_change_other_keys() {
    Configuration configuration = new Configuration();
    configuration.setKey("test");
    configuration.setJsonValue(jsonMapper.readTree("[]"));
    handler.handleBeforeCreateOrSave(configuration);
    assertEquals(jsonMapper.readTree("[]"), configuration.getJsonValue());
  }
}
