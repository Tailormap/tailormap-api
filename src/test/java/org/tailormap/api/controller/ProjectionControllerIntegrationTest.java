/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog;

@PostgresIntegrationTest
@AutoConfigureMockMvc
@Execution(ExecutionMode.CONCURRENT)
class ProjectionControllerIntegrationTest {

  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @ParameterizedTest
  @ValueSource(strings = {"EPSG:28992", "EPSG:3857", "EPSG:4326", "EPSG:3031"})
  void get_known_projection(String code) throws Exception {
    String epsgCode = code.substring(CoordinateReferenceSystemCatalog.EPSG_PREFIX.length());
    mockMvc.perform(get(apiBasePath + "/projection/" + code))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(header().string("Cache-Control", containsString("max-age=")))
        .andExpect(jsonPath("$.key").value(code))
        .andExpect(jsonPath("$.value").value(startsWith(code.equals("EPSG:4326") ? "GEOGCS[" : "PROJCS[")))
        .andExpect(jsonPath("$.value").value(endsWith("AUTHORITY[\"EPSG\",\"" + epsgCode + "\"]]")))
        .andExpect(jsonPath("$.object").doesNotExist());
  }

  @ParameterizedTest
  @ValueSource(strings = {"EPSG:999999", "28992", "FOO:28992", "doesNotExist"})
  void get_unknown_projection(String code) throws Exception {
    mockMvc.perform(get(apiBasePath + "/projection/" + code))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404));
  }
}
