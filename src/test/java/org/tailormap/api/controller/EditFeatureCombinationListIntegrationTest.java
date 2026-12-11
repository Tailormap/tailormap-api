/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestJson.json;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.persistence.Group.ADMIN;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.tailormap.api.annotation.PostgresIntegrationTest;

/** Checking values against the combination lists of the feature type when creating and editing a feature. */
@PostgresIntegrationTest
@AutoConfigureMockMvc
// Inserts and deletes features in the spatial test databases, so it must not run concurrently with tests that
// count or export those features
@Isolated
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EditFeatureCombinationListIntegrationTest {
  private static final String OBSERVATION_URL =
      "/app/forms/layer/lyr:snapshot-geoserver:postgis:observation/edit/feature";

  /** Birds, House sparrow, Singing, Adult; Surveyor One. Matches all combination lists. */
  private static final String MATCHING_FID = "observation.1";

  /** Birds and Badger, which does not match the (species_group, species) list. */
  private static final String NOT_MATCHING_FID = "observation.5";

  @Autowired
  private WebApplicationContext context;

  private MockMvc mockMvc;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  /** Without the security filter chain (and its CSRF check), like {@link EditFeatureControllerIntegrationTest}. */
  @BeforeAll
  void initialize() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  private static Map<String, Object> newObservation(String speciesGroup, String species) {
    return Map.of(
        "attributes",
        Map.of(
            "geom",
            "POINT(133040 457800)",
            "species_group",
            speciesGroup,
            "species",
            species,
            "surveyor",
            "Surveyor One",
            "surveyor_email",
            "one@example.com"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void post_matching_values() throws Exception {
    final String url = apiBasePath + OBSERVATION_URL;
    final String body = mockMvc.perform(post(url)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(newObservation("Mammals", "Hedgehog"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attributes.species").value("Hedgehog"))
        .andReturn()
        .getResponse()
        .getContentAsString();

    final String deleteUrl = url + "/" + JsonPath.read(body, "$.__fid");
    mockMvc.perform(delete(deleteUrl).with(setServletPath(deleteUrl))).andExpect(status().isNoContent());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void post_not_matching_values() throws Exception {
    final String url = apiBasePath + OBSERVATION_URL;
    mockMvc.perform(post(url)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(newObservation("Birds", "Hedgehog"))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message")
            .value("Combination of values not allowed by combination list (species_group, species):"
                + " species_group \"Birds\", species \"Hedgehog\""));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void patch_not_matching_stored_value() throws Exception {
    final String url = apiBasePath + OBSERVATION_URL + "/" + MATCHING_FID;
    mockMvc.perform(patch(url)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("attributes", Map.of("species", "Badger")))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message")
            .value("Combination of values not allowed by combination list (species_group, species):"
                + " species_group \"Birds\", species \"Badger\""));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void patch_attribute_not_in_a_list_of_not_matching_feature() throws Exception {
    final String url = apiBasePath + OBSERVATION_URL + "/" + NOT_MATCHING_FID;
    mockMvc.perform(patch(url)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of(
                "attributes", Map.of("remark", "Stored values that do not match a combination list")))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attributes.species").value("Badger"));
  }
}
