/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.StaticTestData.getResourceString;
import static org.tailormap.api.TestJson.json;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import okhttp3.Headers;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;

@PostgresIntegrationTest
class GeoServiceAdminControllerIntegrationTest {
  @Autowired
  private WebApplicationContext context;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  @Value("classpath:/wms/test_capabilities.xml")
  private Resource wmsTestCapabilities;

  @Value("classpath:/wms/test_capabilities_updated.xml")
  private Resource wmsTestCapabilitiesUpdated;

  @Value("classpath:/wms/service_exception_1_0_0.xml")
  private Resource wmsServiceException1_0_0;

  @Value("classpath:/wms/service_exception_1_3_0.xml")
  private Resource wmsServiceException1_3_0;

  private static String getGeoServicePOSTBody(String url) {
    return json(Map.of("protocol", "wms", "title", "test", "url", url));
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void refresh_capabilities() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    String body = getResourceString(wmsTestCapabilities);
    final Headers contentType = new Headers(new String[] {"Content-Type", "application/vnd.ogc.wms_xml"});

    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(
          new MockResponse.Builder().headers(contentType).body(body).build());
      server.start();

      String url = server.url("/test-wms").toString();
      String geoServicePOSTBody = getGeoServicePOSTBody(url);

      MvcResult result = mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(geoServicePOSTBody))
          .andExpect(status().isCreated())
          .andExpect(redirectedUrlPattern("**" + adminBasePath + "/geo-services/*"))
          .andReturn();

      assertNotNull(result.getResponse().getRedirectedUrl());

      result = mockMvc.perform(
              get(result.getResponse().getRedirectedUrl()).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.id").isNotEmpty())
          .andExpect(jsonPath("$.layers").isArray())
          .andExpect(jsonPath("$.layers.length()").value(2))
          .andExpect(jsonPath("$.layers[0].title").value("Test Layer 1"))
          .andExpect(jsonPath("$.layers[0].crs.length()").value(4))
          .andExpect(jsonPath(
              "$.layers[0].crs",
              Matchers.containsInAnyOrder("EPSG:900913", "EPSG:4326", "EPSG:3857", "EPSG:28992")))
          .andExpect(jsonPath("$.layers[0].children[0]").value(1))
          .andExpect(jsonPath("$.layers[1].name").value("Layer2"))
          // Child layer inherits all parent CRSes, should not duplicate those to save space
          .andExpect(jsonPath("$.layers[1].crs.length()").value(0))
          .andReturn();

      String serviceId = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
      String selfLink = JsonPath.read(result.getResponse().getContentAsString(), "$._links.self.href");

      assertEquals(
          "GetCapabilities",
          Objects.requireNonNull(Objects.requireNonNull(server.takeRequest(10, TimeUnit.SECONDS))
                  .getUrl())
              .queryParameter("REQUEST"));

      // This capabilities document has an extra layer
      body = getResourceString(wmsTestCapabilitiesUpdated);
      server.enqueue(
          new MockResponse.Builder().headers(contentType).body(body).build());

      mockMvc.perform(post(adminBasePath + "/geo-services/%s/refresh-capabilities".formatted(serviceId)))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", equalTo(selfLink)));

      assertEquals(
          "GetCapabilities",
          Objects.requireNonNull(Objects.requireNonNull(server.takeRequest(10, TimeUnit.SECONDS))
                  .getUrl())
              .queryParameter("REQUEST"));

      mockMvc.perform(get(selfLink).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.id").isNotEmpty())
          .andExpect(jsonPath("$.layers").isArray())
          .andExpect(jsonPath("$.layers.length()").value(3))
          .andExpect(jsonPath("$.layers[0].title").value("Test Layer 1"))
          .andExpect(jsonPath("$.layers[0].crs.length()").value(2))
          .andExpect(jsonPath("$.layers[0].crs", Matchers.containsInAnyOrder("EPSG:28992", "EPSG:900913")))
          .andExpect(jsonPath("$.layers[0].children[0]").value(1))
          .andExpect(jsonPath("$.layers[0].children[1]").value(2))
          .andExpect(jsonPath("$.layers[1].name").value("Layer2"))
          .andExpect(jsonPath("$.layers[1].crs.length()").value(1))
          .andExpect(jsonPath("$.layers[1].crs[0]").value("EPSG:3857"))
          .andExpect(jsonPath("$.layers[2].name").value("Layer3"))
          .andExpect(jsonPath("$.layers[2].crs.length()").value(1))
          .andExpect(jsonPath("$.layers[2].crs[0]").value("EPSG:4326"));
    }
  }

  @Test
  @WithMockUser(username = "some-user")
  void refresh_capabilities_user_not_allowed() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    mockMvc.perform(post(adminBasePath + "/geo-services/snapshot-geoserver/refresh-capabilities"))
        .andExpect(status().isForbidden());
  }

  @Test
  @WithMockUser(
      username = "some-user",
      authorities = {Group.REFRESH_CAPABILITIES})
  void refresh_capabilities_geo_service_not_found() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    mockMvc.perform(post(adminBasePath + "/geo-services/does-not-exist/refresh-capabilities"))
        .andExpect(status().isNotFound());
  }

  @Test
  @WithMockUser(
      username = "some-user",
      authorities = {Group.REFRESH_CAPABILITIES})
  void refresh_capabilities_user_allowed() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    mockMvc.perform(post(adminBasePath + "/geo-services/snapshot-geoserver/refresh-capabilities"))
        .andExpect(status().isOk());
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void load_service_with_service_exception() throws Exception {

    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headers(new Headers(new String[] {"Content-Type", "text/xml"}))
          .body(getResourceString(wmsServiceException1_0_0))
          .build());

      server.start();

      String url = server.url("/test-wms").toString();
      String geoServicePOSTBody = getGeoServicePOSTBody(url);

      mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(geoServicePOSTBody))
          .andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.message")
              .value("Error loading WMS capabilities: code: InvalidParameterValue: locator:"
                  + " service: Example error message"));

      server.enqueue(new MockResponse.Builder()
          .headers(new Headers(new String[] {"Content-Type", "text/xml"}))
          .body(getResourceString(wmsServiceException1_3_0))
          .build());

      mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(geoServicePOSTBody))
          .andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.message")
              .value("Error loading WMS capabilities: code: SomeCode: locator: somewhere: An"
                  + " example error text."));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void check_cors_header_is_saved() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headers(new Headers(new String[] {
            "Content-Type",
            "application/vnd.ogc.wms_xml",
            "Access-Control-Allow-Origin",
            "https://my-origin"
          }))
          .body(getResourceString(wmsTestCapabilities))
          .build());
      server.start();

      String url = server.url("/test-wms").toString();
      String geoServicePOSTBody = getGeoServicePOSTBody(url);

      MvcResult result = mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(geoServicePOSTBody))
          .andExpect(status().isCreated())
          .andReturn();

      assertNotNull(result.getResponse().getRedirectedUrl());

      mockMvc.perform(get(result.getResponse().getRedirectedUrl()).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.serviceCapabilities.corsAllowOrigin").value("https://my-origin"));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void create_ogc_api_tiles_service() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headers(new Headers(new String[] {"Content-Type", "application/json"}))
          .body("""
{"dataType": "map", "crs": "http://www.opengis.net/def/crs/EPSG/0/28992", "links": []}
""")
          .build());
      server.start();

      String url = server.url("/collections/test/map/tiles/NetherlandsRDNewQuad")
          .toString();

      // Saving also writes a row in the history table, which needs the protocol in its check constraint
      MvcResult result = mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(json(Map.of("protocol", "ogcapitiles", "title", "test tiles", "url", url))))
          .andExpect(status().isCreated())
          .andReturn();

      assertNotNull(result.getResponse().getRedirectedUrl());

      mockMvc.perform(get(result.getResponse().getRedirectedUrl()).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.protocol").value("ogcapitiles"))
          .andExpect(jsonPath("$.layers.length()").value(1))
          .andExpect(jsonPath("$.layers[0].name").value("ogcapitiles"))
          .andExpect(jsonPath("$.layers[0].title").value("test tiles"))
          .andExpect(jsonPath("$.layers[0].crs[0]").value("EPSG:28992"));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void create_ogc_api_tiles_service_not_a_tileset() throws Exception {
    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build(); // Required for Spring Data Rest APIs

    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headers(new Headers(new String[] {"Content-Type", "application/json"}))
          .body("{\"title\": \"A landing page\", \"links\": []}")
          .build());
      server.start();

      String url = server.url("/ogc/tiles/v1").toString();

      mockMvc.perform(post(adminBasePath + "/geo-services/new")
              .param("catalogNodeId", "GeoServiceAdminController")
              .contentType(MediaType.APPLICATION_JSON)
              .content(json(Map.of("protocol", "ogcapitiles", "title", "test tiles", "url", url))))
          .andExpect(status().isInternalServerError())
          .andExpect(
              jsonPath("$.message").value("Not an OGC API - Tiles tileset: no crs property with a URI"));
    }
  }
}
