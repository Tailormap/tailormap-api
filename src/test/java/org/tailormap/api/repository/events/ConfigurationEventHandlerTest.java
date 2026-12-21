/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.persistence.json.Bounds;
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
          new Bounds().minx(635.0).miny(306595.0).maxx(284300.0).maxy(636982.0)),
      "EPSG:4326",
      new Entry("EPSG:4326", "WGS 84", CrsType.GEOGRAPHIC, "°", "World", null));

  private final JsonMapper jsonMapper = new JsonMapper();

  private ConfigurationEventHandler handler;

  @BeforeEach
  void setUp() throws Exception {
    CoordinateReferenceSystemCatalog catalog = mock(CoordinateReferenceSystemCatalog.class);
    when(catalog.get(anyString(), any()))
        .thenAnswer(invocation -> Optional.ofNullable(
            CATALOG.get(invocation.<String>getArgument(0).toUpperCase(Locale.ROOT))));
    handler = new ConfigurationEventHandler(catalog, jsonMapper);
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
"areaOfUse":"Netherlands","bounds":{"minx":635.0,"miny":306595.0,"maxx":284300.0,"maxy":636982.0}},
{"code":"EPSG:4326","name":"WGS 84","type":"geographic","unit":"°","areaOfUse":"World","bounds":null}]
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

  @Test
  void should_not_change_other_keys() {
    Configuration configuration = new Configuration();
    configuration.setKey("test");
    configuration.setJsonValue(jsonMapper.readTree("[]"));
    handler.handleBeforeCreateOrSave(configuration);
    assertEquals(jsonMapper.readTree("[]"), configuration.getJsonValue());
  }
}
