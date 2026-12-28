/*
 * Copyright (C) 2021 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.persistence.Group;
import org.tailormap.api.repository.ConfigurationRepository;

@AutoConfigureMockMvc
@PostgresIntegrationTest
@Execution(ExecutionMode.CONCURRENT)
class AppControllerIntegrationTest {
  @Autowired
  private MockMvc mockMvc;

  @Autowired
  ConfigurationRepository configurationRepository;

  @Autowired
  EntityManager entityManager;

  @Value("${tailormap-api.base-path}")
  private String basePath;

  @Test
  void returns_default_when_no_arguments() throws Exception {
    mockMvc.perform(get(basePath + "/app").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.kind").value("app"))
        .andExpect(jsonPath("$.name").value("default"))
        .andExpect(jsonPath("$.title").value("Tailormap demo"))
        .andExpect(jsonPath("$.components").isArray())
        .andExpect(jsonPath("$.components.length()").value(4))
        .andExpect(jsonPath("$.components[0].type").value("SIMPLE_SEARCH"))
        .andExpect(jsonPath("$.components[0].config.enabled").value(true))
        .andExpect(jsonPath("$.components[0].config.municipalities").value("0344"))
        .andExpect(jsonPath("$.components[1].type").value("EDIT"))
        .andExpect(jsonPath("$.components[1].config.enabled").value(true))
        .andExpect(jsonPath("$.styling.primaryColor").isEmpty())
        .andExpect(
            jsonPath(
                "$.styling.logo",
                matchesPattern(
                    "^http://localhost/api/uploads/app-logo/[\\da-f]{8}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{12}/gradient\\.svg$")))
        .andExpect(jsonPath("$.filterGroups").isArray())
        .andExpect(jsonPath("$.filterGroups.length()").value(2))
        .andExpect(jsonPath("$.filterGroups[0].id").value("filtergroup1"))
        .andExpect(jsonPath("$.filterGroups[1].id").value("filtergroup2"))
        .andExpect(jsonPath("$.filterGroups[0].filters[0].id").value("filter1"))
        .andExpect(jsonPath("$.filterGroups[1].filters[0].id").value("filter3"));
  }

  @Test
  /* this test changes database content but reverses it after the test */
  @Transactional
  void not_found_when_no_default() throws Exception {
    Configuration defaultApp =
        configurationRepository.findByKey(Configuration.DEFAULT_APP).orElseThrow();
    entityManager.remove(defaultApp);
    mockMvc.perform(get(basePath + "/app").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404))
        .andExpect(jsonPath("$.message").value("Not Found"));
    Configuration defaultAppConfig = new Configuration();
    defaultAppConfig.setKey(Configuration.DEFAULT_APP);
    defaultAppConfig.setValue(defaultApp.getValue());
    entityManager.persist(defaultAppConfig);
  }

  @Test
  /* this test changes database content */
  @Transactional
  void not_found_when_default_not_exists() throws Exception {
    Configuration defaultApp =
        configurationRepository.findByKey(Configuration.DEFAULT_APP).orElseThrow();
    defaultApp.setValue("non existing app!");
    mockMvc.perform(get(basePath + "/app").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404))
        .andExpect(jsonPath("$.message").value("Not Found"));
    defaultApp.setValue("default");
  }

  @Test
  void finds_by_name() throws Exception {
    String path = basePath + "/app/default";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.kind").value("app"))
        .andExpect(jsonPath("$.name").value("default"));
  }

  @Test
  void not_found_by_name() throws Exception {
    String path = basePath + "/app/waldo";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404));
  }

  @Test
  void finds_service_viewer() throws Exception {
    String path = basePath + "/service/snapshot-geoserver";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.kind").value("service"))
        .andExpect(jsonPath("$.name").value("snapshot-geoserver"))
        .andExpect(jsonPath("$.title").value("Test GeoServer"));
  }

  @Test
  void rejects_service_viewer_with_projection_that_is_not_selected() throws Exception {
    // EPSG:4326 is a valid CRS, but not selected in PopulateTestData
    String path = basePath + "/service/snapshot-geoserver";
    mockMvc.perform(get(path)
            .param("projection", "EPSG:4326")
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  void service_viewer_uses_selected_projection() throws Exception {
    String path = basePath + "/service/snapshot-geoserver/map";
    mockMvc.perform(get(path)
            .param("projection", "EPSG:3034")
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.crs.code").value("EPSG:3034"));
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void service_viewer_without_base_app_uses_selected_crs_of_service() throws Exception {
    // Without a base app there are no authorization rules, so only an admin can view it
    // This service only supports EPSG:28992, which is not the first selected CRS in PopulateTestData
    String path = basePath + "/service/b3p-mapproxy-luchtfoto/map";
    mockMvc.perform(get(path)
            .param("base", "none")
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.crs.code").value("EPSG:28992"));
  }

  @Test
  void not_found_unpublished_service_viewer() throws Exception {
    String path = basePath + "/service/openbasiskaart";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404))
        .andExpect(jsonPath("$.message").value("Not Found"));
  }

  @Test
  void should_send_401_when_application_configured() throws Exception {
    String path = basePath + "/app/secured";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(401))
        .andExpect(jsonPath("$.url").value("/login"));
  }

  @Test
  @WithMockUser(username = "test")
  void finds_3d_application() throws Exception {
    String path = basePath + "/app/3d_utrecht";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.kind").value("app"))
        .andExpect(jsonPath("$.name").value("3d_utrecht"))
        .andExpect(jsonPath("$.uiSettings.enable3D").value(true));
  }
}
