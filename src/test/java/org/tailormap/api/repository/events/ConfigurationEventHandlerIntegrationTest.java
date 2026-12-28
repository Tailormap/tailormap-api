/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.persistence.Group;

@PostgresIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConfigurationEventHandlerIntegrationTest {
  @Autowired
  private WebApplicationContext context;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  private MockMvc mockMvc;

  @BeforeAll
  void initialize() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  private String url() {
    return adminBasePath + "/configs/" + Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS;
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void should_reject_unknown_crs() throws Exception {
    mockMvc.perform(patch(url())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"jsonValue\":[{\"code\":\"EPSG:28992\"},{\"code\":\"EPSG:99999\"}]}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void should_reject_removing_crs_in_use() throws Exception {
    // EPSG:28992 is used by the default application
    mockMvc.perform(patch(url())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"jsonValue\":[{\"code\":\"EPSG:3857\"},{\"code\":\"EPSG:3034\"}]}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void should_reject_deleting_selected_crses() throws Exception {
    mockMvc.perform(delete(url())).andExpect(status().isBadRequest());
    mockMvc.perform(get(url()).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk());
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void should_store_catalog_entries_for_codes() throws Exception {
    // The same CRSes as PopulateTestData, which other tests use
    mockMvc.perform(
            patch(url())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    "{\"jsonValue\":[{\"code\":\"EPSG:3857\"},{\"code\":\"EPSG:3034\"},{\"code\":\"EPSG:28992\"}]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jsonValue.length()").value(3))
        .andExpect(jsonPath("$.jsonValue[2].code").value("EPSG:28992"))
        .andExpect(jsonPath("$.jsonValue[2].name").value("Amersfoort / RD New"))
        .andExpect(jsonPath("$.jsonValue[2].type").value("projected"))
        .andExpect(jsonPath("$.jsonValue[2].unit").value("m"))
        .andExpect(jsonPath("$.jsonValue[2].bounds.minx").isNumber());
  }
}
