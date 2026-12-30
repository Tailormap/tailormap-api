/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.hamcrest.Matchers.both;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWithIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelPostgis;
import static org.tailormap.api.controller.TestUrls.layerKadastraalPerceel;
import static org.tailormap.api.controller.TestUrls.layerOsmPolygonPostgis;
import static org.tailormap.api.controller.TestUrls.layerOsmPolygonPostgisEuropeApp;
import static org.tailormap.api.controller.TestUrls.layerWaterdeelOracle;
import static org.tailormap.api.controller.TestUrls.layerWegdeelSqlServer;
import static org.tailormap.api.util.Constants.INDEX_GEOM_FIELD;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junitpioneer.jupiter.Stopwatch;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;

@AutoConfigureMockMvc
@PostgresIntegrationTest
@Execution(ExecutionMode.SAME_THREAD)
@Stopwatch
// Searches the Solr indexes that other tests clear and reindex
@ResourceLock("solr-search-index-documents")
class SearchControllerIntegrationTest {
  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @Autowired
  private MockMvc mockMvc;

  @Test
  void search_postgis() throws Exception {
    final String url = apiBasePath + layerBegroeidTerreindeelPostgis + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "*")
            .param("start", "0"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(0))
        .andExpect(jsonPath("$.total").value(both(greaterThan(3660)).and(lessThanOrEqualTo(3665))))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(10))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid").value(not(contains("wegdeel"))))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).isString())
        // wildcard search == filter, so maxScore is not set
        // .andExpect(jsonPath("$.maxScore").value(closeTo(1.0, 0.001)))
        .andExpect(jsonPath("$.maxScore").isEmpty());
  }

  @Test
  void search_postgis_groen() throws Exception {
    final String url = apiBasePath + layerBegroeidTerreindeelPostgis + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "groen*")
            .param("start", "0"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(0))
        .andExpect(jsonPath("$.total").value(both(greaterThan(3550)).and(lessThanOrEqualTo(3554))))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(10))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid").value(not(contains("wegdeel"))))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).isString())
        // wildcard search == filter, so maxScore is not set
        .andExpect(jsonPath("$.maxScore").isEmpty())
    // .andExpect(jsonPath("$.maxScore").value(closeTo(1.0, 0.1)))
    ;
  }

  @Test
  void search_sql_server_start_at_item_10() throws Exception {
    final String url = apiBasePath + layerWegdeelSqlServer + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "verhard~")
            .param("start", "10"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(10))
        .andExpect(
            jsonPath("$.total").value(both(greaterThanOrEqualTo(50)).and(lessThanOrEqualTo(110))))
        // .andExpect(jsonPath("$.maxScore").isNumber())
        // .andExpect(jsonPath("$.maxScore").value(closeTo(1.0, 0.1)))
        .andExpect(jsonPath("$.maxScore").isEmpty())
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(10))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid").value(not(contains("begroeidterreindeel"))))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).isString());
  }

  @Test
  void search_oracle_layer_without_index() throws Exception {
    final String url = apiBasePath + layerWaterdeelOracle + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "bestaan*"))
        .andExpect(status().isNotFound());
  }

  @Test
  void get_layer_does_not_exist() throws Exception {
    final String url = apiBasePath + "/app/default/layer/lyr:snapshot-geoserver:doesnotexist/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "bestaan*"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message")
            .value("Application layer with id lyr:snapshot-geoserver:doesnotexist not found"));
  }

  @Test
  void get_layer_without_feature_type() throws Exception {
    final String url = apiBasePath + "/app/default/layer/lyr:snapshot-geoserver:BGT/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "bestaan*"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Layer 'BGT' does not have a search index"));
  }

  @Test
  void get_bad_request_query() throws Exception {
    final String url = apiBasePath + layerBegroeidTerreindeelPostgis + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "bestaan*")
            .param("start", "-1"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Error while searching with given query"));
  }

  @Test
  void get_spatial_query_distance() throws Exception {
    final String url = apiBasePath + layerWegdeelSqlServer + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "open")
            .param("start", "0")
            // added in backend
            // .param("fq", "{!geofilt sfield=geometry}")
            .param("pt", "133809 458811")
            .param("d", "0.005"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(0))
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(2))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid").value(startsWithIgnoringCase("wegdeel")))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).isString());
  }

  @Test
  void get_spatial_query_distance_with_bbox() throws Exception {
    final String url = apiBasePath + layerWegdeelSqlServer + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "open")
            .param("start", "0")
            .param("fq", "{!bbox sfield=geometry}")
            .param("pt", "133809 458811")
            .param("d", "0.5"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(0))
        // 989 according to PostGIS, Solr finds slightly more because the index is approximate
        .andExpect(jsonPath("$.total")
            .value(both(greaterThanOrEqualTo(989)).and(lessThanOrEqualTo(1010))))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(10))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid").value(startsWithIgnoringCase("wegdeel")))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).isString());
  }

  /**
   * Test that the search distance is in kilometers. Parcel "MSN02 B 8359" at (130515.168 459858.938) is 63.47 m from
   * the search point, which is the location of parcel "MSN02 B 8355".
   *
   * @param distance search distance in kilometers
   * @param expectedStatus 200 when the parcel is within the distance, 204 when nothing is found
   * @throws Exception when an error occurs
   */
  @ParameterizedTest(name = "parcel at 63.47 m, search distance {0} km -> status {1}")
  @CsvSource({"0.06, 204", "0.07, 200"})
  void should_use_search_distance_in_kilometers(String distance, int expectedStatus) throws Exception {
    final String url = apiBasePath + layerKadastraalPerceel + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "(MSN02 B 8359)")
            .param("start", "0")
            .param("pt", "130549.288 459805.414")
            .param("d", distance))
        .andExpect(status().is(expectedStatus));
  }

  /**
   * Test the search distance for an index in EPSG:3857, in applications with another CRS. "Juliaplantsoen" is 172 m
   * from the search point according to PostGIS (geography on a sphere), but 280 m in the stretched meters of
   * EPSG:3857.
   *
   * @param layerUrl the layer in an application
   * @param point the same search point, in the CRS of the application
   * @param distance search distance in kilometers
   * @param expectedStatus 200 when the feature is within the distance, 204 when nothing is found
   * @throws Exception when an error occurs
   */
  @ParameterizedTest(name = "{0}, feature at 172 m, search distance {2} km -> status {3}")
  @CsvSource({
    layerOsmPolygonPostgis + ", 133960.861 458507.587, 0.16, 204",
    layerOsmPolygonPostgis + ", 133960.861 458507.587, 0.18, 200",
    layerOsmPolygonPostgisEuropeApp + ", 3674715.016 2823126.755, 0.16, 204",
    layerOsmPolygonPostgisEuropeApp + ", 3674715.016 2823126.755, 0.18, 200"
  })
  void should_use_distance_on_the_ground_for_other_crs(
      String layerUrl, String point, String distance, int expectedStatus) throws Exception {
    final String url = apiBasePath + layerUrl + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "Juliaplantsoen")
            .param("start", "0")
            .param("pt", point)
            .param("d", distance))
        .andExpect(status().is(expectedStatus));
  }

  @Test
  void should_return_bad_request_for_invalid_search_point() throws Exception {
    final String url = apiBasePath + layerKadastraalPerceel + "/search";

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "*")
            .param("pt", "abc")
            .param("d", "1"))
        .andExpect(status().isBadRequest());
  }

  /**
   * Test search for Kadastraal Perceel with aanduiding "CTR00 A 655".
   *
   * @param qTerm search term
   * @param totalCount expected total hits
   * @throws Exception when an error occurs
   */
  @ParameterizedTest(name = "query Kadastraal Perceel for : {0} -> hits {1}")
  @CsvSource(textBlock = """
*CTR*, 995
CTR*, 995
CTR0*, 995
CTR00, 995
CTR00*, 995
*CTR00*, 995
(CTR00), 995
(CTR00 ), 995
(CTR00 *), 995
(*CTR00 *), 995
(CTR00 A*), 304
(*CTR00 A*), 304
(A 655), 1
A searchFields:655, 1
(*A 655*), 1
(*A 65*), 8
""")
  void get_aanduiding(String qTerm, int totalCount) throws Exception {
    final String url = apiBasePath + layerKadastraalPerceel + "/search";
    final int documentsCount = Math.min(totalCount, 10);

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", qTerm)
            .param("start", "0"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.start").value(0))
        .andExpect(jsonPath("$.total").value(both(greaterThan(0)).and(lessThanOrEqualTo(totalCount))))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents.length()").value(documentsCount))
        .andExpect(jsonPath("$.documents[0].fid").isString())
        .andExpect(jsonPath("$.documents[0].fid")
            .value(containsString("kadastraal_perceel.NL.IMKAD.KadastraalObject")))
        .andExpect(jsonPath("$.documents[0].displayValues").isArray())
        .andExpect(jsonPath("$.documents[0]." + INDEX_GEOM_FIELD).value(startsWithIgnoringCase("POINT")))
        .andExpect(jsonPath("$.maxScore").isEmpty());
  }

  @Test
  void get_unquoted_whitespace() throws Exception {
    final String url = apiBasePath + layerKadastraalPerceel + "/search";
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("q", "A 655")
            .param("start", "0"))
        .andExpect(status().isNoContent());
  }
}
