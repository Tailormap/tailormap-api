/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.prometheus;

import io.micrometer.core.instrument.Metrics;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Service for managing Prometheus-related operations. This service can be used to manage Prometheus-related operations
 * such as querying and managing metrics stored in the Prometheus instance.
 */
@Component
public class PrometheusService {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  @Value("${tailormap-api.prometheus-api-url}")
  private String prometheusUrl;

  private final RestClient restClient;

  public PrometheusService(RestClient.Builder restClientBuilder) {
    this.restClient = restClientBuilder
        .requestFactory(new SimpleClientHttpRequestFactory())
        .build();
  }

  /** Check if the Prometheus server is available by sending a simple query. */
  public boolean isPrometheusAvailable() {
    try {
      long startTime = System.nanoTime();
      ResponseEntity<String> response = restClient
          .get()
          .uri(prometheusUrl + "/query?query=up")
          .retrieve()
          .toEntity(String.class);
      Metrics.timer("tailormap_prometheus_ping").record(System.nanoTime() - startTime, TimeUnit.NANOSECONDS);
      if (response.getStatusCode() == HttpStatus.OK) {
        return true;
      } else {
        logger.warn("Prometheus server is not available: {}", response.getStatusCode());
        return false;
      }
    } catch (Exception e) {
      logger.debug("Error checking Prometheus availability", e);
      return false;
    }
  }
  /**
   * Executes a Prometheus query and returns the result.
   *
   * @param promQuery the Prometheus query to execute
   * @return the result of the query as a JSON node
   * @throws JacksonException if there is an error processing the JSON response
   * @throws IOException if there is an error executing the query
   * @see PrometheusResultProcessor
   */
  public JsonNode executeQuery(String promQuery) throws JacksonException, IOException {
    ResponseEntity<String> response;
    URI promUrl = UriComponentsBuilder.fromUriString(prometheusUrl)
        .path("/query")
        .queryParam("query", promQuery)
        .build()
        .toUri();
    logger.trace("Executing Prometheus query (GET): {}", promUrl);
    try {
      response = restClient.get().uri(promUrl).retrieve().toEntity(String.class);
      if (response.getStatusCode() != HttpStatus.OK) {
        logger.error("Failed to execute Prometheus query: {}", response.getStatusCode());
        throw new IOException("Failed to execute Prometheus query: " + response.getStatusCode());
      }
    } catch (RestClientException e) {
      logger.error("Error executing Prometheus query: {}", e.getMessage());
      throw new IOException("Error executing Prometheus query: " + e.getMessage(), e);
    }

    final JsonNode jsonResponse = new JsonMapper().readTree(response.getBody());
    logger.trace("Prometheus query response: {}", jsonResponse.toPrettyString());

    if (!"success".equals(jsonResponse.path("status").asString())) {
      logger.error(
          "Prometheus query failed: {}", jsonResponse.path("error").asString());
      throw new IOException(
          "Prometheus query failed: " + jsonResponse.path("error").asString());
    }
    return jsonResponse;
  }

  /**
   * Executes a Prometheus delete query.
   *
   * @param metricMatches the Prometheus metric matches to be deleted
   * @throws IOException if there is an error executing the delete query
   */
  public void deleteMetric(String... metricMatches) throws IOException, URISyntaxException {
    final URL url = UriComponentsBuilder.fromUriString(prometheusUrl)
        .path("/admin/tsdb/delete_series")
        .queryParam("match[]", (Object[]) metricMatches)
        .build()
        .toUri()
        .toURL();
    logger.trace("Deleting metrics using (PUT): {}", url);
    HttpURLConnection httpURLConnection = (HttpURLConnection) url.openConnection();
    httpURLConnection.setRequestMethod("PUT");

    if (httpURLConnection.getResponseCode() != HttpStatus.NO_CONTENT.value()) {
      throw new IOException("Failed to delete Prometheus metric: " + httpURLConnection.getResponseCode());
    }
  }

  /**
   * Executes a Prometheus tombstone query.
   *
   * @throws IOException if there is an error executing the delete query
   */
  public void cleanTombstones() throws IOException, URISyntaxException {
    final URL url = new URI(prometheusUrl + "/admin/tsdb/clean_tombstones").toURL();
    HttpURLConnection httpURLConnection = (HttpURLConnection) url.openConnection();
    httpURLConnection.setRequestMethod("PUT");

    if (httpURLConnection.getResponseCode() != HttpStatus.NO_CONTENT.value()) {
      throw new IOException("Failed to cleanup Prometheus tombstones: " + httpURLConnection.getResponseCode());
    }
  }
}
