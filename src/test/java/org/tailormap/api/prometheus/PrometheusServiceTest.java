/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.prometheus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.junit5.StartStop;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

class PrometheusServiceTest {
  @StartStop
  private final MockWebServer server = new MockWebServer();

  private PrometheusService prometheusService;

  @BeforeEach
  void setUp() {
    prometheusService = new PrometheusService(RestClient.builder());
    ReflectionTestUtils.setField(
        prometheusService, "prometheusUrl", server.url("/api/v1").toString());
  }

  private void enqueue(HttpStatus status, String body) {
    server.enqueue(new MockResponse.Builder()
        .code(status.value())
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build());
  }

  private void assertUpQueryRequested() throws InterruptedException {
    assertEquals(1, server.getRequestCount());
    RecordedRequest request = server.takeRequest();
    assertEquals("GET", request.getMethod());
    assertEquals("/api/v1/query?query=up", request.getTarget());
  }

  @Test
  void is_prometheus_available_returns_true_for_successful_response() throws Exception {
    enqueue(HttpStatus.OK, "{\"status\":\"success\"}");

    assertTrue(prometheusService.isPrometheusAvailable());

    assertUpQueryRequested();
  }

  @Test
  void is_prometheus_available_returns_false_for_http_error() throws Exception {
    enqueue(HttpStatus.SERVICE_UNAVAILABLE, "");

    assertFalse(prometheusService.isPrometheusAvailable());

    assertUpQueryRequested();
  }

  @Test
  void execute_query_returns_successful_response() throws Exception {
    enqueue(HttpStatus.OK, "{\"status\":\"success\",\"data\":{\"result\":[]}}");

    JsonNode response = prometheusService.executeQuery("up");

    assertEquals("success", response.path("status").asString());
    assertTrue(response.path("data").path("result").isArray());
    assertUpQueryRequested();
  }

  @Test
  void execute_query_throws_io_exception_for_prometheus_error() throws Exception {
    enqueue(HttpStatus.OK, "{\"status\":\"error\",\"error\":\"bad query\"}");

    IOException exception = assertThrows(IOException.class, () -> prometheusService.executeQuery("up"));

    assertTrue(exception.getMessage().contains("bad query"));
    assertUpQueryRequested();
  }

  @Test
  void execute_query_throws_io_exception_for_http_error() throws Exception {
    enqueue(HttpStatus.INTERNAL_SERVER_ERROR, "");

    IOException exception = assertThrows(IOException.class, () -> prometheusService.executeQuery("up"));

    assertTrue(exception.getMessage().contains("Error executing Prometheus query"));
    assertInstanceOf(RestClientException.class, exception.getCause());
    assertUpQueryRequested();
  }
}
