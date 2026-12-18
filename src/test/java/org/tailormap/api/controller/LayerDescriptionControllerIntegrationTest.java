/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelOgcApiFeatures;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelPostgis;
import static org.tailormap.api.controller.TestUrls.layerProxiedWithAuthInPublicApp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;

@PostgresIntegrationTest
@AutoConfigureMockMvc
@Execution(ExecutionMode.CONCURRENT)
class LayerDescriptionControllerIntegrationTest {
  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @Test
  void app_not_found_404() throws Exception {
    final String path = apiBasePath + "/app/1234/layer/76/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Not Found"));
  }

  @Test
  void public_app() throws Exception {
    final String path = apiBasePath + layerBegroeidTerreindeelPostgis + "/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.featureTypeName").value("begroeidterreindeel"))
        .andExpect(jsonPath("$.geometryAttribute").value("geom"))
        .andExpect(jsonPath("$.id").value("lyr:snapshot-geoserver:postgis:begroeidterreindeel"))
        .andExpect(jsonPath("$.serviceId").value("snapshot-geoserver"))
        .andExpect(jsonPath("$.attributes").isArray())
        .andExpect(jsonPath("$.attributes[?(@.name == 'relatievehoogteligging')].type")
            .value("integer"))
        .andExpectAll(
            jsonPath("$.attributes[?(@.name == 'terminationdate')]").doesNotHaveJsonPath(),
            jsonPath("$.attributes[?(@.name == 'geom_kruinlijn')]").doesNotHaveJsonPath())
        .andExpect(
            jsonPath("$.attributes[?(@.name == 'gmlid')].nullable").value(false))
        // the primary key is set to editable in the test data, which only applies when creating a feature
        .andExpect(
            jsonPath("$.attributes[?(@.name == 'gmlid')].editable").value(true))
        .andExpect(jsonPath("$.attributes[?(@.name == 'gmlid')].primaryKey")
            .value(true))
        .andExpect(jsonPath("$.attributes[?(@.name == 'bronhouder')].primaryKey")
            .value(false))
        .andExpect(jsonPath("$.editable").value(true))
        .andExpect(jsonPath("$.attachmentAttributes.length()").value(1))
        .andExpect(jsonPath("$.attachmentAttributes[0].attributeName").value("bijlage"));
  }

  @Test
  void combination_lists() throws Exception {
    final String path = apiBasePath + "/app/forms/layer/lyr:snapshot-geoserver:postgis:observation/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.featureTypeName").value("observation"))
        .andExpect(jsonPath("$.editable").value(true))
        .andExpect(jsonPath("$.combinationLists.length()").value(5))
        .andExpect(jsonPath("$.combinationLists[0].attributes[0]").value("species_group"))
        .andExpect(jsonPath("$.combinationLists[0].attributes[1]").value("species"))
        .andExpect(jsonPath("$.combinationLists[0].rows[0][0]").value("Birds"))
        .andExpect(jsonPath("$.combinationLists[0].rows[0][1]").value("House sparrow"));
  }

  @Test
  void app_layer_with_feature_type_but_no_editable_setting() throws Exception {
    final String path =
        apiBasePath + "/app/default/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.featureTypeName").value("begroeidterreindeel"))
        .andExpect(jsonPath("$.geometryAttribute").value("geom"))
        .andExpect(jsonPath("$.id").value("lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel"))
        .andExpect(jsonPath("$.serviceId").value("snapshot-geoserver-proxied"))
        .andExpect(jsonPath("$.attributes").isArray())
        .andExpect(jsonPath("$.attributes[?(@.name == 'relatievehoogteligging')].type")
            .value("integer"))
        .andExpect(
            jsonPath("$.attributes[?(@.name == 'gmlid')].nullable").value(false))
        // the primary key is set to editable in the test data, which only applies when creating a feature
        .andExpect(
            jsonPath("$.attributes[?(@.name == 'gmlid')].editable").value(true))
        .andExpect(jsonPath("$.attributes[?(@.name == 'gmlid')].primaryKey")
            .value(true))
        .andExpect(jsonPath("$.attributes[?(@.name == 'bronhouder')].primaryKey")
            .value(false))
        .andExpect(jsonPath("$.editable").value(false));
  }

  @Test
  void ogc_api_features_layer_has_no_feature_type() throws Exception {
    final String path = apiBasePath + layerBegroeidTerreindeelOgcApiFeatures + "/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Layer does not have feature type"));
  }

  @Test
  void wms_secured_app_should_be_denied() throws Exception {
    final String path =
        apiBasePath + "/app/secured/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(401))
        .andExpect(jsonPath("$.url").value("/login"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void secured_app_granted_but_no_feature_type() throws Exception {
    final String path = apiBasePath + "/app/secured/layer/lyr:openbasiskaart-proxied:osm/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Layer does not have feature type"));
  }

  @Test
  @WithMockUser(
      username = "foo",
      authorities = {"test-foo"})
  void authorization_service_allowed_but_layer_denied() throws Exception {
    final String bgtPath = apiBasePath + "/app/secured-auth/layer/lyr:filtered-snapshot-geoserver:BGT/describe";

    mockMvc.perform(get(bgtPath).accept(MediaType.APPLICATION_JSON).with(setServletPath(bgtPath)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @WithMockUser(
      username = "foo",
      authorities = {"test-foo"})
  void authorization_service_allowed_and_layer_allowed() throws Exception {

    final String begroeidterreindeelPath = apiBasePath
        + "/app/secured-auth/layer/lyr:filtered-snapshot-geoserver:postgis:begroeidterreindeel/describe";

    mockMvc.perform(get(begroeidterreindeelPath)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(begroeidterreindeelPath)))
        .andExpect(status().isNotFound());
  }

  @Test
  @WithMockUser(
      username = "foo",
      authorities = {"test-foo", "test-baz"})
  void authorization_application_layer_authorization_conflicting_allowed_denied() throws Exception {
    final String bgtPath = apiBasePath + "/app/secured-auth/layer/lyr:filtered-snapshot-geoserver:BGT/describe";

    mockMvc.perform(get(bgtPath).accept(MediaType.APPLICATION_JSON).with(setServletPath(bgtPath)))
        .andExpect(status().isNotFound());
  }

  @Test
  @WithMockUser(
      username = "foo",
      authorities = {"test-bar"})
  void authorization_access_to_layer_but_not_application() throws Exception {
    final String bgtPath = apiBasePath + "/app/secured-auth/layer/lyr:filtered-snapshot-geoserver:BGT/describe";

    mockMvc.perform(get(bgtPath).accept(MediaType.APPLICATION_JSON).with(setServletPath(bgtPath)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void wms_secured_proxy_not_in_public_app() throws Exception {
    final String path = apiBasePath + layerProxiedWithAuthInPublicApp + "/describe";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isForbidden());
  }
}
