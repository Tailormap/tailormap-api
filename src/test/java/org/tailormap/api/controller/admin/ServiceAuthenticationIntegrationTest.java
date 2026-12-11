/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestJson.json;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;

/** Passwords of geo services and feature sources are accepted but never returned (HTM-2273). */
@PostgresIntegrationTest
@AutoConfigureMockMvc
class ServiceAuthenticationIntegrationTest {
  private static final String GEO_SERVICE_ID = "htm-2273-test";

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  private static MockHttpServletRequestBuilder withJson(MockHttpServletRequestBuilder request, Object body) {
    return request.with(csrf())
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .content(json(body));
  }

  private static Map<String, String> authentication(String username, String password) {
    return Map.of("method", "password", "username", username, "password", password);
  }

  private String storedPassword(String table, Object id) {
    return jdbcTemplate.queryForObject(
        "select authentication->>'password' from " + table + " where id = ?", String.class, id);
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void geo_service_password_is_write_only() throws Exception {
    String url = adminBasePath + "/geo-services/" + GEO_SERVICE_ID;
    try {
      mockMvc.perform(withJson(
              post(adminBasePath + "/geo-services"),
              Map.of(
                  "id",
                  GEO_SERVICE_ID,
                  "protocol",
                  "wms",
                  "title",
                  "HTM-2273 test",
                  "url",
                  "https://example.com/wms",
                  "authentication",
                  authentication("user", "secret"))))
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.authentication.username").value("user"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("secret", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.username").value("user"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());

      // An empty password keeps the stored password
      mockMvc.perform(withJson(patch(url), Map.of("authentication", authentication("user2", ""))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.username").value("user2"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("secret", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(withJson(patch(url), Map.of("authentication", authentication("user2", "changed"))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("changed", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(withJson(patch(url), Map.of("title", "HTM-2273 test changed")))
          .andExpect(status().isOk());
      assertEquals("changed", storedPassword("geo_service", GEO_SERVICE_ID));
    } finally {
      mockMvc.perform(delete(url).with(csrf()));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void feature_source_password_is_write_only() throws Exception {
    Long id = jdbcTemplate.queryForObject("select id from feature_source where title = 'PostGIS'", Long.class);
    String password = storedPassword("feature_source", id);
    String url = adminBasePath + "/feature-sources/" + id;

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.authentication.username").value("geodata"))
        .andExpect(jsonPath("$.authentication.password").doesNotExist());

    // The admin frontend sends an empty password when it is not changed
    mockMvc.perform(withJson(patch(url), Map.of("authentication", authentication("geodata", ""))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.authentication.password").doesNotExist());
    assertEquals(password, storedPassword("feature_source", id));
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void user_password_is_not_returned() throws Exception {
    mockMvc.perform(get(adminBasePath + "/users/user").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value("user"))
        .andExpect(jsonPath("$.password").doesNotExist());
  }
}
