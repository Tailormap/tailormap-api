/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static ch.rasc.sse.eventbus.SseEvent.DEFAULT_EVENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestJson.json;

import ch.rasc.sse.eventbus.SseEvent;
import ch.rasc.sse.eventbus.SseEventBus;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;

/**
 * Passwords and secrets are accepted but never returned, not in API responses and not in the admin server-sent events
 * (HTM-2273, HTM-2482).
 */
@PostgresIntegrationTest
@AutoConfigureMockMvc
class ServiceAuthenticationIntegrationTest {
  private static final String GEO_SERVICE_ID = "htm-2273-test";
  private static final String SSE_CLIENT_ID = "htm-2482-test";

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private JdbcClient jdbcClient;

  /** The admin event bus that {@code EntityEventPublisher} sends entity events to. */
  @MockitoSpyBean(name = "eventBus")
  private SseEventBus eventBus;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  @BeforeEach
  void subscribe_to_admin_events() {
    // EntityEventPublisher only sends events when there are subscribers. Subscribe like the admin frontend does,
    // instead
    // of stubbing the spy: the scheduled keep-alive calls the event bus from another thread.
    eventBus.createSseEmitter(SSE_CLIENT_ID, DEFAULT_EVENT);
  }

  @AfterEach
  void unsubscribe_from_admin_events() {
    eventBus.unregisterClient(SSE_CLIENT_ID);
  }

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
    return jdbcClient
        .sql("select authentication->>'password' from " + table + " where id = :id")
        .param("id", id)
        .query(String.class)
        .single();
  }

  private String storedClientSecret(long id) {
    return jdbcClient
        .sql("select client_secret from oidcconfiguration where id = :id")
        .param("id", id)
        .query(String.class)
        .single();
  }

  /**
   * Checks that entity events were sent for the entity, and that none of them contains one of the secrets.
   *
   * @param entityId the id of the entity, as in the entity event
   * @param secrets the passwords and secrets that must not be in any event
   */
  private void assertEventsWithoutSecrets(Object entityId, String... secrets) {
    List<String> events = mockingDetails(eventBus).getInvocations().stream()
        .filter(invocation -> invocation.getMethod().getName().equals("handleEvent"))
        .map(invocation -> String.valueOf(((SseEvent) invocation.getArgument(0)).data()))
        .filter(data -> data.contains("\"id\":\"" + entityId + "\""))
        .toList();
    assertFalse(events.isEmpty(), "No entity events sent for " + entityId);
    for (String event : events) {
      for (String secret : secrets) {
        assertFalse(event.contains(secret), "Secret in entity event: " + event);
      }
    }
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
                  authentication("user", "geo-service-secret-1"))))
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.authentication.username").value("user"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("geo-service-secret-1", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.username").value("user"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());

      // An empty password keeps the stored password
      mockMvc.perform(withJson(patch(url), Map.of("authentication", authentication("user2", ""))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.username").value("user2"))
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("geo-service-secret-1", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(withJson(
              patch(url), Map.of("authentication", authentication("user2", "geo-service-secret-2"))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals("geo-service-secret-2", storedPassword("geo_service", GEO_SERVICE_ID));

      mockMvc.perform(withJson(patch(url), Map.of("title", "HTM-2273 test changed")))
          .andExpect(status().isOk());
      assertEquals("geo-service-secret-2", storedPassword("geo_service", GEO_SERVICE_ID));

      assertEventsWithoutSecrets(GEO_SERVICE_ID, "geo-service-secret-1", "geo-service-secret-2");
    } finally {
      mockMvc.perform(delete(url).with(csrf()));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void feature_source_password_is_write_only() throws Exception {
    long id = jdbcClient
        .sql("select id from feature_source where title = 'PostGIS'")
        .query(Long.class)
        .single();
    String password = storedPassword("feature_source", id);
    String url = adminBasePath + "/feature-sources/" + id;

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.authentication.username").value("geodata"))
        .andExpect(jsonPath("$.authentication.password").doesNotExist());

    // The admin frontend sends an empty password when it is not changed. The notes are changed so the feature
    // source
    // is updated and an entity event is sent.
    try {
      mockMvc.perform(withJson(
              patch(url),
              Map.of("notes", "HTM-2482 test", "authentication", authentication("geodata", ""))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.authentication.password").doesNotExist());
      assertEquals(password, storedPassword("feature_source", id));

      assertEventsWithoutSecrets(id, password);
    } finally {
      Map<String, Object> notes = new HashMap<>();
      notes.put("notes", null);
      mockMvc.perform(withJson(patch(url), notes));
    }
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

    String url = adminBasePath + "/users/htm-2482-test";
    try {
      mockMvc.perform(withJson(
              post(adminBasePath + "/users"),
              Map.of("username", "htm-2482-test", "password", "Kq8#vLp2-user-secret")))
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.password").doesNotExist());
      mockMvc.perform(withJson(patch(url), Map.of("name", "HTM-2482 test")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.password").doesNotExist());

      // Neither the password nor its hash
      assertEventsWithoutSecrets("htm-2482-test", "Kq8#vLp2-user-secret", "{bcrypt}");
    } finally {
      mockMvc.perform(delete(url).with(csrf()));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void oidc_client_secret_is_write_only() throws Exception {
    mockMvc.perform(withJson(
            post(adminBasePath + "/oidc-configurations"),
            Map.of(
                "name",
                "HTM-2482 test",
                "clientId",
                "client",
                "clientSecret",
                "abc-oidc-secret-1",
                // Not reachable, so synchronizing the client registrations fails quickly
                "issuerUrl",
                "http://127.0.0.1:1",
                "userNameAttribute",
                "name")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.clientSecret").doesNotExist())
        .andExpect(jsonPath("$.clientSecretHint").value("abc"));
    long id = jdbcClient
        .sql("select id from oidcconfiguration where name = 'HTM-2482 test'")
        .query(Long.class)
        .single();
    String url = adminBasePath + "/oidc-configurations/" + id;
    try {
      assertEquals("abc-oidc-secret-1", storedClientSecret(id));

      mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.clientSecret").doesNotExist())
          .andExpect(jsonPath("$.clientSecretHint").value("abc"));

      // Without the client secret, the stored secret is kept. A hint sent back is ignored.
      mockMvc.perform(withJson(patch(url), Map.of("clientId", "client2", "clientSecretHint", "xyz")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.clientSecretHint").value("abc"));
      assertEquals("abc-oidc-secret-1", storedClientSecret(id));

      // An empty client secret keeps the stored secret too
      mockMvc.perform(withJson(patch(url), Map.of("clientId", "client3", "clientSecret", "")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.clientSecretHint").value("abc"));
      assertEquals("abc-oidc-secret-1", storedClientSecret(id));

      mockMvc.perform(withJson(patch(url), Map.of("clientSecret", "def-oidc-secret-2")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.clientSecret").doesNotExist())
          .andExpect(jsonPath("$.clientSecretHint").value("def"));
      assertEquals("def-oidc-secret-2", storedClientSecret(id));

      assertEventsWithoutSecrets(id, "abc-oidc-secret-1", "def-oidc-secret-2");
    } finally {
      mockMvc.perform(delete(url).with(csrf()));
    }
  }

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void secrets_are_not_exported() throws Exception {
    mockMvc.perform(get(adminBasePath + "/temporaryTokens").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());

    // Only query methods annotated with @RestResource(exported = true) are offered under /search (PMD rule
    // ExplicitRestResourceExport). Without any, /search is not found.
    mockMvc.perform(get(adminBasePath + "/geo-services/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());
    mockMvc.perform(get(adminBasePath + "/feature-sources/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());
    mockMvc.perform(get(adminBasePath + "/uploads/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._links.findByCategory").exists())
        .andExpect(jsonPath("$._links.findByFilename").doesNotExist());
  }
}
