/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.IntegrationTestOrdering.FIRST_INTEGRATION_TEST_ORDER;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelPostgis;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelWfs11;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelWfs20;
import static org.tailormap.api.controller.TestUrls.layerGemeentegebiedWfs;
import static org.tailormap.api.controller.TestUrls.layerGemeentegebiedWfs11;
import static org.tailormap.api.controller.TestUrls.layerKastSecuredWfs20;
import static org.tailormap.api.controller.TestUrls.layerNwbWegvakkenWfs;
import static org.tailormap.api.controller.TestUrls.layerOsmPolygonPostgis;
import static org.tailormap.api.controller.TestUrls.layerProvinciesWfs;
import static org.tailormap.api.controller.TestUrls.layerProxiedWithAuthInPublicApp;
import static org.tailormap.api.controller.TestUrls.layerWaterdeelOracle;
import static org.tailormap.api.controller.TestUrls.layerWegdeelSqlServer;

import com.jayway.jsonpath.JsonPath;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junitpioneer.jupiter.DefaultTimeZone;
import org.junitpioneer.jupiter.Stopwatch;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.WKTReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.viewer.model.Service;

@AutoConfigureMockMvc
@PostgresIntegrationTest
@Execution(value = ExecutionMode.SAME_THREAD)
@Stopwatch
@Order(FIRST_INTEGRATION_TEST_ORDER)
class FeaturesControllerIntegrationTest {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  private static final String controllerPath = "/features";
  private static final String provinciesWfs = layerProvinciesWfs + controllerPath;
  private static final String osm_polygonUrlPostgis = layerOsmPolygonPostgis + controllerPath;
  private static final String begroeidterreindeelUrlPostgis = layerBegroeidTerreindeelPostgis + controllerPath;
  private static final String begroeidterreindeelUrlWfs11 = layerBegroeidTerreindeelWfs11 + controllerPath;
  private static final String begroeidterreindeelUrlWfs20 = layerBegroeidTerreindeelWfs20 + controllerPath;
  private static final String gemeentegebiedUrlWfs = layerGemeentegebiedWfs + controllerPath;
  private static final String nwbWegvakkenUrlWfs = layerNwbWegvakkenWfs + controllerPath;
  private static final String waterdeelUrlOracle = layerWaterdeelOracle + controllerPath;
  private static final String wegdeelUrlSqlserver = layerWegdeelSqlServer + controllerPath;
  private static final String gemeentegebiedUrlWfs11 = layerGemeentegebiedWfs11 + controllerPath;

  private static final int provinciesWFSTotalCount = 12;

  private static final int begroeidterreindeelTotalCount = 3662;
  private static final int waterdeelTotalCount = 282;
  private static final int wegdeelTotalCount = 5934;
  private static final int osm_polygonTotalCount = 102467;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.default-page-size}")
  private int pageSize;

  @Value("${tailormap-api.max-page-size}")
  private int maxPageSize;

  static Stream<Arguments> databaseArgumentsProvider() {
    return Stream.of(
        // docker host,table,url, feature count
        arguments(begroeidterreindeelUrlPostgis, begroeidterreindeelTotalCount),
        arguments(waterdeelUrlOracle, waterdeelTotalCount),
        arguments(wegdeelUrlSqlserver, wegdeelTotalCount),
        arguments(osm_polygonUrlPostgis, osm_polygonTotalCount));
  }

  static Stream<Arguments> differentFeatureSourcesProvider() {
    return Stream.of(
        arguments(provinciesWfs),
        arguments(begroeidterreindeelUrlPostgis),
        arguments(waterdeelUrlOracle),
        arguments(wegdeelUrlSqlserver),
        arguments(osm_polygonUrlPostgis));
  }

  /**
   * some test queries for the applayers (database/wfs featuretypes).
   *
   * @return a list of arguments for the test methods
   *     <p>see <a href="https://docs.geotools.org/latest/userguide/library/cql/ecql.html">ECQL</a>
   */
  static Stream<Arguments> filtersProvider() {
    return Stream.of(
        // equals
        arguments(begroeidterreindeelUrlPostgis, "identificatie='L0002.5854010e82af4892986b8ec57bde6413'", 1),
        arguments(waterdeelUrlOracle, "IDENTIFICATIE='W0636.729e31bc9e154f2c9fb72a9c733e7d64'", 1),
        arguments(wegdeelUrlSqlserver, "identificatie='G0344.9cbe9a54d127406087e76c102c6ddc45'", 1),
        arguments(provinciesWfs, "naam='Noord-Holland'", 1),
        arguments(provinciesWfs, "code='26'", 1),
        // greater than
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging > 0", 2),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING > 0", 0),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging > 0", 152),
        // less than
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging < 0", 0),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING < 0", 1),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging < 0", 0),
        // equals or greater than
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging>=0", begroeidterreindeelTotalCount),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING>=0", waterdeelTotalCount - 1),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging>=0", wegdeelTotalCount),
        // equals or less than
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging<=0", 3660),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING<=0", waterdeelTotalCount),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging<=0", 5782),
        // in between
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging between -2 and 0", 3660),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING between -2 and 0", waterdeelTotalCount),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging between -2 and 0", 5782),
        // not in between / outside
        arguments(begroeidterreindeelUrlPostgis, "relatievehoogteligging not between -2 and 0", 2),
        arguments(waterdeelUrlOracle, "RELATIEVEHOOGTELIGGING not between -2 and 0", 0),
        arguments(wegdeelUrlSqlserver, "relatievehoogteligging not between -2 and 0", 152),
        // null value
        // terminationdate is hidden for begroeidterreindeel, see
        // hidden_or_unknown_attribute_in_filter_is_rejected()
        arguments(waterdeelUrlOracle, "TERMINATIONDATE is null", waterdeelTotalCount),
        arguments(wegdeelUrlSqlserver, "terminationdate is null", wegdeelTotalCount),
        // not null value
        arguments(begroeidterreindeelUrlPostgis, "identificatie is not null", begroeidterreindeelTotalCount),
        arguments(waterdeelUrlOracle, "IDENTIFICATIE is not null", waterdeelTotalCount),
        arguments(wegdeelUrlSqlserver, "identificatie is not null", wegdeelTotalCount),
        // date equals w/ string argument (automatic conversion)
        arguments(begroeidterreindeelUrlPostgis, "creationdate='2016-04-18'", 980),
        arguments(waterdeelUrlOracle, "CREATIONDATE='2016-04-18'", 86),
        arguments(wegdeelUrlSqlserver, "creationdate='2016-04-18'", 2179),
        // date equals w/ TEQUALS function
        arguments(begroeidterreindeelUrlPostgis, "creationdate tequals 2016-04-18T00:00:00", 980),
        arguments(waterdeelUrlOracle, "CREATIONDATE tequals 2016-04-18T00:00:00", 86),
        arguments(wegdeelUrlSqlserver, "creationdate tequals 2016-04-18T00:00:00", 2179),
        // before date
        arguments(begroeidterreindeelUrlPostgis, "creationdate before 2016-04-18T00:00:00Z", 747),
        arguments(waterdeelUrlOracle, "CREATIONDATE before 2016-04-18T00:00:00Z", 71),
        arguments(wegdeelUrlSqlserver, "creationdate before 2016-04-18T00:00:00Z", 1178),
        // after date
        arguments(begroeidterreindeelUrlPostgis, "creationdate after 2016-04-18T00:00:00", 1935),
        arguments(begroeidterreindeelUrlPostgis, "creationdate after 2016-04-18T00:00:00Z", 1935),
        arguments(begroeidterreindeelUrlPostgis, "creationdate after 2016-04-18T00:00:00+01:00", 1935),
        arguments(waterdeelUrlOracle, "CREATIONDATE after 2016-04-18T00:00:00", 125),
        arguments(wegdeelUrlSqlserver, "creationdate after 2016-04-18T00:00:00", 2577),
        // between dates
        arguments(
            begroeidterreindeelUrlPostgis,
            "creationdate during 2016-04-18T00:00:00/2018-04-18T00:00:00",
            2217),
        arguments(waterdeelUrlOracle, "CREATIONDATE during 2016-04-18T00:00:00/2018-04-18T00:00:00", 157),
        arguments(wegdeelUrlSqlserver, "creationdate during 2016-04-18T00:00:00/2018-04-18T00:00:00", 3864),
        // not between dates
        arguments(
            begroeidterreindeelUrlPostgis,
            "creationdate before 2016-04-18T00:00:00 or creationdate after 2018-04-18T00:00:00",
            1445),
        arguments(
            waterdeelUrlOracle,
            "CREATIONDATE before 2016-04-18T00:00:00 or CREATIONDATE after 2018-04-18T00:00:00",
            125),
        arguments(
            wegdeelUrlSqlserver,
            "creationdate before 2016-04-18T00:00:00 or creationdate after 2018-04-18T00:00:00",
            2070),
        // or w/ 3 expressions
        arguments(
            begroeidterreindeelUrlPostgis,
            "creationdate after 2016-04-18T00:00:00Z or lv_publicatiedatum before 2019-11-20T17:09:52Z or lv_publicatiedatum after 2022-01-27T13:50:39Z",
            // value depends on timezone, this is for Europe/Amsterdam. For UTC it is 3522.
            3518),
        arguments(
            waterdeelUrlOracle,
            "CREATIONDATE after 2016-04-18T00:00:00Z or LV_PUBLICATIEDATUM before 2019-11-20T17:09:52Z or LV_PUBLICATIEDATUM after 2022-01-27T13:50:39Z",
            257),
        arguments(
            wegdeelUrlSqlserver,
            "creationdate after 2016-04-18T00:00:00Z or lv_publicatiedatum before 2019-11-20T17:09:52Z or lv_publicatiedatum after 2022-01-27T13:50:39Z",
            5591),
        // and w/ 2 expressions
        arguments(
            begroeidterreindeelUrlPostgis,
            "creationdate after 2016-04-18T00:00:00Z and lv_publicatiedatum before 2019-11-20T17:09:52Z",
            // value depends on timezone, this is for Europe/Amsterdam. For UTC it is 1264.
            1271),
        arguments(
            waterdeelUrlOracle,
            "CREATIONDATE after 2016-04-18T00:00:00Z and LV_PUBLICATIEDATUM before 2019-11-20T17:09:52Z",
            77),
        arguments(
            wegdeelUrlSqlserver,
            "creationdate after 2016-04-18T00:00:00Z and lv_publicatiedatum before 2019-11-20T17:09:52Z",
            // value depends on timezone, this is for Europe/Amsterdam. For UTC it is 1933.
            1963),
        // attributes and spatial filter
        arguments(
            begroeidterreindeelUrlPostgis,
            "(((creationdate BEFORE 2025-06-05T00:00:00.000Z) "
                + "AND (plus_fysiekvoorkomen IN ('bodembedekkers','bosplantsoen','gras- en kruidachtigen'))) "
                + "AND INTERSECTS(geom, POLYGON((130957.92 459473.76,130251.16 459329.34,130752.6 458663.66,130957.92 459473.76))))",
            63),
        // attributes and combined spatial filter
        arguments(
            begroeidterreindeelUrlPostgis,
            "(((creationdate BEFORE 2025-06-05T00:00:00.000Z) "
                + "AND (plus_fysiekvoorkomen IN ('bodembedekkers','bosplantsoen','gras- en kruidachtigen'))) "
                + "AND INTERSECTS(geom, GEOMETRYCOLLECTION(POLYGON((130957.92 459473.76,130251.16 459329.34,130752.6 458663.66,130957.92 459473.76)),LINESTRING(130357.85 459641.55,130750.94 459685.97))))",
            69),
        arguments(
            begroeidterreindeelUrlPostgis,
            "(((creationdate BEFORE 2025-06-05T00:00:00.000Z) AND (plus_fysiekvoorkomen IN"
                + " ('bodembedekkers','bosplantsoen','gras- en kruidachtigen'))) "
                + "AND INTERSECTS(geom, SRID=28992;GEOMETRYCOLLECTION(POLYGON((130957.92 459473.76,130251.16 459329.34,130752.6 458663.66,130957.92 459473.76)),LINESTRING(130357.85 459641.55,130750.94 459685.97))))",
            69),
        // (not) like / ilike
        arguments(begroeidterreindeelUrlPostgis, "class like 'grasland%'", 85),
        arguments(
            begroeidterreindeelUrlPostgis,
            "class not like 'grasland%'",
            begroeidterreindeelTotalCount - 85),
        arguments(waterdeelUrlOracle, "CLASS like '%vlakte'", 16),
        arguments(wegdeelUrlSqlserver, "surfacematerial like '%verhard'", 106),
        arguments(provinciesWfs, "naam like '%-Holland'", 2),
        arguments(provinciesWfs, "naam ilike '%-holland'", 2));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void broken_filter_not_supported() throws Exception {
    final String url = apiBasePath + wegdeelUrlSqlserver;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("filter", "naam or Utrecht")
            .param("page", "1"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void error_reading_features_should_be_reported() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            // relatievehoogteligging is an integer column, the database gives an error for this filter. An
            // unknown attribute is rejected before reading features.
            .param("filter", "relatievehoogteligging = 'not a number'")
            .param("page", "1"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(500))
        .andExpect(jsonPath("$.message")
            .value(containsString("Error reading features of feature type \"begroeidterreindeel\"")));
  }

  static Stream<Arguments> hiddenOrUnknownAttributeFilters() {
    return Stream.of(
        // hidden in the feature type settings
        arguments(begroeidterreindeelUrlPostgis, "terminationdate is null"),
        arguments(begroeidterreindeelUrlPostgis, "geom_kruinlijn is not null"),
        arguments(provinciesWfs, "ligtInLandCode = 'NL'"),
        // hidden in the app layer settings
        arguments(begroeidterreindeelUrlPostgis, "begroeidterreindeeloptalud = true"),
        // hidden only in the app layer settings, the feature type has no hidden attributes
        arguments(wegdeelUrlSqlserver, "eindregistratie is null"),
        // hidden attribute in a nested expression
        arguments(begroeidterreindeelUrlPostgis, "class = 'x' OR strLength(terminationdate) > 0"),
        // not an attribute of the feature type
        arguments(begroeidterreindeelUrlPostgis, "does_not_exist IN ('1000')"));
  }

  /** A filter must not use hidden attributes, otherwise their values can be found by filtering (HTM-2413). */
  @ParameterizedTest
  @MethodSource("hiddenOrUnknownAttributeFilters")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void hidden_or_unknown_attribute_in_filter_is_rejected(String appLayerUrl, String filterECQL) throws Exception {
    final String url = apiBasePath + appLayerUrl;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("filter", filterECQL)
            .param("page", "1"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value(containsString("Filter uses an unavailable attribute")));
  }

  /** Same check for the filter of a feature info (x/y) request. */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void hidden_attribute_in_filter_with_xy_is_rejected() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "131034")
            .param("y", "458806")
            .param("distance", "10")
            .param("filter", "terminationdate is null"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value(containsString("Filter uses an unavailable attribute")));
  }

  private static ResultMatcher[] provinciesWFSResultMatchers() {
    return new ResultMatcher[] {
      jsonPath("$.features[0].attributes.identificatie").doesNotHaveJsonPath(),
      jsonPath("$.features[0].attributes.ligtInLandCode").doesNotHaveJsonPath(),
      jsonPath("$.features[0].attributes.fuuid").doesNotHaveJsonPath(),
      jsonPath("$.columnMetadata").isArray(),
      jsonPath("$.columnMetadata").isNotEmpty(),
      jsonPath("$.template").isNotEmpty(),
      jsonPath("$.attributesCollapsed").value(false),
      jsonPath("$.columnMetadata[?(@.name == 'naam')].alias").value("Naam"),
      jsonPath("$.columnMetadata[?(@.name == 'identificatie')].name").isEmpty(),
      jsonPath("$.columnMetadata[?(@.name == 'ligtInLandCode')].name").isEmpty(),
      jsonPath("$.columnMetadata[?(@.name == 'fuuid')].name").isEmpty(),
    };
  }

  /**
   * requires layer "Provinciegebied" with id 2 and with wfs attributes to be configured, will fail if configured
   * postgres database is unavailable.
   *
   * @throws Exception if any
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_produce_for_valid_input_pdok_betuurlijkegebieden() throws Exception {
    final String url = apiBasePath + provinciesWfs;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "141247")
            .param("y", "458118")
            .param("simplify", "true"))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("26"))
        .andExpectAll(provinciesWFSResultMatchers());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_produce_for_valid_input_pdok_betuurlijkegebieden_without_simplifying() throws Exception {
    final String url = apiBasePath + provinciesWfs;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "141247")
            .param("y", "458118")
            .param("simplify", "false")
            .param("geometryInAttributes", "true"))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("26"))
        .andExpectAll(provinciesWFSResultMatchers())
        .andReturn();

    String body = result.getResponse().getContentAsString();
    String geometry = JsonPath.parse(body).read("$.features[0].geometry").toString();
    String geomAttribute =
        JsonPath.parse(body).read("$.features[0].attributes.geom").toString();
    assertEquals(geometry, geomAttribute, "geometry and geom attribute should be equal when not simplified");
  }

  /**
   * request 2 pages data from the bestuurlijke gebieden WFS featuretype provincies.
   *
   * @throws Exception if any
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  @Disabled("This test is not reliable, it depends on the WFS implementation of PDOK")
  void should_return_non_empty_featurecollections_for_valid_page_from_wfs() throws Exception {
    // bestuurlijke gebieden WFS; provincies
    // page 1
    final String url = apiBasePath + provinciesWfs;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        // Features sorted by default by first configured attribute: naam
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Drenthe"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("22"))
        .andExpectAll(provinciesWFSResultMatchers())
        .andReturn();

    String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> page1Features = JsonPath.read(body, "$.features");
    assertEquals(
        pageSize,
        page1Features.size(),
        () -> "there should be " + pageSize + " provinces in the list, but was " + page1Features.size());

    // page 2
    result =
        // bestuurlijke gebieden WFS; provincies
        mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
                .with(setServletPath(url))
                .param("page", "2"))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
            .andExpect(jsonPath("$.page").value(2))
            .andExpect(jsonPath("$.pageSize").value(pageSize))
            .andExpect(jsonPath("$.features").isArray())
            .andExpect(jsonPath("$.features").isNotEmpty())
            .andExpectAll(provinciesWFSResultMatchers())
            .andReturn();

    body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");

    List<Service> page2Features = JsonPath.read(body, "$.features");
    assertEquals(
        2,
        page2Features.size(),
        () -> "there should be 2 provinces in the list, but was " + page2Features.size());

    // check for duplicates
    int retrievedFeatsCount = page1Features.size() + page2Features.size();
    page2Features.addAll(page1Features);
    assertEquals(
        retrievedFeatsCount,
        (int) page2Features.stream().distinct().count(),
        "there should be no duplicates in 2 sequential pages");
  }

  /**
   * request an out-of-range page of data from the bestuurlijke gebieden WFS featuretype provincies.
   *
   * @throws Exception if any
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_empty_feature_collection_for_out_of_range_page_from_wfs() throws Exception {
    // bestuurlijke gebieden WFS; provincies
    // page 3
    final String url = apiBasePath + provinciesWfs;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "3"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(3))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isEmpty())
        .andReturn();
    String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> features = JsonPath.read(body, "$.features");
    assertEquals(0, features.size(), "there should be 0 provinces in the list");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_use_default_page_size_when_not_specified() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andReturn();

    List<?> features = JsonPath.read(result.getResponse().getContentAsString(), "$.features");
    assertEquals(pageSize, features.size(), "number of returned features should equal the default page size");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_use_custom_page_size_when_specified() throws Exception {
    int requestedPageSize = pageSize - 1; // smaller than default, so the data set has enough rows
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("pageSize", String.valueOf(requestedPageSize)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(requestedPageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andReturn();

    List<?> features = JsonPath.read(result.getResponse().getContentAsString(), "$.features");
    assertEquals(
        requestedPageSize, features.size(), "number of returned features should equal the requested page size");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_cap_page_size_at_max_page_size() throws Exception {
    int oversizedPageSize = maxPageSize + 100; // well above the configured maxPageSize
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("pageSize", String.valueOf(oversizedPageSize)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(maxPageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andReturn();

    List<?> features = JsonPath.read(result.getResponse().getContentAsString(), "$.features");
    assertEquals(maxPageSize, features.size(), "number of returned features should be capped at maxPageSize");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_default_sorted_feature_collections_for_no_or_invalid_sorting_from_wfs() throws Exception {
    // page 1, sort by naam, no direction
    final String url = apiBasePath + provinciesWfs;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("sortBy", "naam"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Drenthe"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("22"))
        .andExpect(jsonPath("$.features[9]").isMap())
        .andExpect(jsonPath("$.features[9]").isNotEmpty())
        .andExpect(jsonPath("$.features[9].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[9].geometry").isEmpty())
        .andExpect(jsonPath("$.features[9].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[9].attributes.code").value("26"))
        .andExpectAll(provinciesWFSResultMatchers());

    // page 1, sort by naam, invalid direction
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("sortBy", "naam")
            .param("sortOrder", "invalid"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Drenthe"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("22"))
        .andExpect(jsonPath("$.features[9]").isMap())
        .andExpect(jsonPath("$.features[9]").isNotEmpty())
        .andExpect(jsonPath("$.features[9].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[9].geometry").isEmpty())
        .andExpect(jsonPath("$.features[9].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[9].attributes.code").value("26"))
        .andExpectAll(provinciesWFSResultMatchers());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_sorted_featurecollections_for_valid_sorting_from_wfs() throws Exception {
    // bestuurlijke gebieden WFS; provincies
    // page 1, sort ascending by naam
    final String url = apiBasePath + provinciesWfs;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("sortBy", "naam")
            .param("sortOrder", "asc"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Drenthe"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("22"))
        .andExpect(jsonPath("$.features[9]").isMap())
        .andExpect(jsonPath("$.features[9]").isNotEmpty())
        .andExpect(jsonPath("$.features[9].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[9].geometry").isEmpty())
        .andExpect(jsonPath("$.features[9].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[9].attributes.code").value("26"))
        .andExpectAll(provinciesWFSResultMatchers());

    // page 1, sort descending by naam
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("sortBy", "naam")
            .param("sortOrder", "desc"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(provinciesWFSTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Zuid-Holland"))
        .andExpect(jsonPath("$.features[0].attributes.code").value("28"))
        .andExpect(jsonPath("$.features[8]").isMap())
        .andExpect(jsonPath("$.features[8]").isNotEmpty())
        .andExpect(jsonPath("$.features[8].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[8].geometry").isEmpty())
        .andExpect(jsonPath("$.features[8].attributes.naam").value("Gelderland"))
        .andExpect(jsonPath("$.features[8].attributes.code").value("25"))
        .andExpectAll(provinciesWFSResultMatchers());
  }

  private static ResultMatcher[] begroeidterreindeelPostgisResultMatchers() {
    return new ResultMatcher[] {
      jsonPath("$.template").isEmpty(),
      jsonPath("$.attributesCollapsed").value(false),
      jsonPath("$.columnMetadata[?(@.name == 'gmlid')].alias").value("GML ID"),
      jsonPath("$.columnMetadata").isArray(),
      jsonPath("$.columnMetadata.length()").value(14),
      // Verify attributeOrder
      jsonPath("$.columnMetadata[0].name").value("identificatie"),
      jsonPath("$.columnMetadata[1].name").value("bronhouder"),
      jsonPath("$.columnMetadata[2].name").value("class"),
      // Verify attributes not hidden but also not in attributeOrder are added after sorted
      // attributes, in feature type order
      jsonPath("$.columnMetadata[3].name").value("gmlid"),
      jsonPath("$.columnMetadata[4].name").value("lv_publicatiedatum"),
      jsonPath("$.columnMetadata[5].name").value("creationdate"),
      jsonPath("$.columnMetadata[6].name").value("tijdstipregistratie"),
      jsonPath("$.columnMetadata[7].name").value("eindregistratie"),
      jsonPath("$.columnMetadata[8].name").value("inonderzoek"),
      jsonPath("$.columnMetadata[9].name").value("relatievehoogteligging"),
      jsonPath("$.columnMetadata[10].name").value("bgt_status"),
      jsonPath("$.columnMetadata[11].name").value("plus_status"),
      jsonPath("$.columnMetadata[12].name").value("plus_fysiekvoorkomen"),
      jsonPath("$.columnMetadata[13].name").value("geom"),
    };
  }

  private List<String> getPageAttributeValues(String url, int page, String sortBy, String sortOrder, String attribute)
      throws Exception {
    MockHttpServletRequestBuilder request = get(url).accept(MediaType.APPLICATION_JSON)
        .with(setServletPath(url))
        .param("page", String.valueOf(page));
    if (sortBy != null) {
      request = request.param("sortBy", sortBy);
    }
    if (sortOrder != null) {
      request = request.param("sortOrder", sortOrder);
    }
    MvcResult result = mockMvc.perform(request)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(page))
        .andExpect(jsonPath("$.features.length()").value(pageSize))
        .andReturn();
    List<Object> values =
        JsonPath.parse(result.getResponse().getContentAsString()).read("$.features[*].attributes." + attribute);
    return values.stream().map(String::valueOf).toList();
  }

  private static void assertSortedAcrossPages(List<String> page1, List<String> page2, boolean ascending) {
    List<String> both = new ArrayList<>(page1);
    both.addAll(page2);
    List<String> expected = new ArrayList<>(both);
    expected.sort(ascending ? Comparator.naturalOrder() : Comparator.reverseOrder());
    assertEquals(expected, both, "features should be sorted across pages, not per page");
  }

  /**
   * GeoTools does not send a sort order to a WFS 2.0.0 server and sorts each page in memory, see
   * {@link org.tailormap.api.geotools.wfs.SortingWFSClient}. Test both a MapServer (PDOK) and a GeoServer WFS.
   */
  @ParameterizedTest
  @MethodSource("wfs20SortArgumentsProvider")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_sort_across_pages_with_wfs_2_0_0(String url, String attribute, String sortOrder) throws Exception {
    url = apiBasePath + url;
    boolean ascending = "asc".equals(sortOrder);
    List<String> page1 = getPageAttributeValues(url, 1, attribute, sortOrder, attribute);
    List<String> page2 = getPageAttributeValues(url, 2, attribute, sortOrder, attribute);
    assertSortedAcrossPages(page1, page2, ascending);
  }

  static Stream<Arguments> wfs20SortArgumentsProvider() {
    return Stream.of(
        arguments(gemeentegebiedUrlWfs, "code", "asc"),
        arguments(gemeentegebiedUrlWfs, "code", "desc"),
        arguments(begroeidterreindeelUrlWfs20, "identificatie", "asc"),
        arguments(begroeidterreindeelUrlWfs20, "identificatie", "desc"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_attributes_collapsed_when_configured_in_template() throws Exception {
    final String url = apiBasePath + gemeentegebiedUrlWfs;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.template").isNotEmpty())
        .andExpect(jsonPath("$.attributesCollapsed").value(true));
  }

  /**
   * Without a sort order a WFS uses the natural order of the server, which in practice is stable across pages. Pages
   * must not overlap.
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_page_in_natural_order_without_sorting_with_wfs_2_0_0() throws Exception {
    final String url = apiBasePath + gemeentegebiedUrlWfs;
    List<String> page1 = getPageAttributeValues(url, 1, null, null, "code");
    List<String> page2 = getPageAttributeValues(url, 2, null, null, "code");
    assertTrue(page1.stream().noneMatch(page2::contains), "pages should not overlap");
    // The same page again gives the same features
    assertEquals(page2, getPageAttributeValues(url, 2, null, null, "code"));
  }

  /**
   * NWB wegvakken has a date attribute which GeoTools parses as a non-serializable {@code Instant} with WFS 2.0.0.
   * Sorting a page in memory then fails, which happened for every page even without a sort order.
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_page_wfs_with_non_serializable_attributes() throws Exception {
    final String url = apiBasePath + nwbWegvakkenUrlWfs;
    List<String> page1 = getPageAttributeValues(url, 1, null, null, "wvkId");
    List<String> page2 = getPageAttributeValues(url, 2, null, null, "wvkId");
    assertTrue(page1.stream().noneMatch(page2::contains), "pages should not overlap");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_sorted_feature_collections_for_valid_sorting_from_database() throws Exception {
    // begroeidterreindeel from postgis
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    // page 1, sort ascending by gmlid
    mockMvc.perform(get(url).with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON)
            .param("page", "1")
            .param("sortBy", "gmlid")
            .param("sortOrder", "asc"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(begroeidterreindeelTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpectAll(begroeidterreindeelPostgisResultMatchers())
        .andExpect(
            jsonPath("$.features[0].__fid").value("begroeidterreindeel.000f22d5ea3eace21bd39111a7212bd9"));

    // page 1, sort descending by gmlid
    mockMvc.perform(get(url).with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON)
            .param("page", "1")
            .param("sortBy", "gmlid")
            .param("sortOrder", "desc"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(begroeidterreindeelTotalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpectAll(begroeidterreindeelPostgisResultMatchers())
        .andExpect(
            jsonPath("$.features[0].__fid").value("begroeidterreindeel.fff17bee0b9f3c51db387a0ecd364457"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void get_by_fid_from_database() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", StaticTestData.get("begroeidterreindeel__fid_edit"))
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpectAll(begroeidterreindeelPostgisResultMatchers())
        .andExpect(jsonPath("$.features[0].__fid").value(StaticTestData.get("begroeidterreindeel__fid_edit")))
        .andExpect(jsonPath("$.features[0].attributes.geom").isEmpty());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void get_by_fid_from_database_with_geometry() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlPostgis;
    mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", StaticTestData.get("begroeidterreindeel__fid_edit"))
            .param("geometryInAttributes", "true")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpectAll(begroeidterreindeelPostgisResultMatchers())
        .andExpect(jsonPath("$.features[0].__fid").value(StaticTestData.get("begroeidterreindeel__fid_edit")))
        .andExpect(jsonPath("$.features[0].attributes.geom").isNotEmpty());
  }

  static Stream<Arguments> curvedGeometryLayersProvider() {
    return Stream.of(arguments(begroeidterreindeelUrlPostgis), arguments(begroeidterreindeelUrlWfs20));
  }

  /**
   * The GML 3.1.1 parser GeoTools uses for WFS 1.1.0 can't read circular arcs and throws an
   * UnsupportedOperationException, check that the error is reported.
   */
  @Test
  void should_return_error_for_curved_geometry_with_wfs_1_1_0() throws Exception {
    final String url = apiBasePath + begroeidterreindeelUrlWfs11;
    mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", "begroeidterreindeel.79a12591fe5d76bbc61588f37237d203")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(500))
        .andExpect(jsonPath("$.message")
            .value(allOf(
                containsString(
                    "Error reading features of feature type \"postgis:begroeidterreindeel\""),
                containsString("Curve segment ArcString is not supported"))));
  }

  /**
   * The PostGIS BGT data contains circular arcs, which GeoServer outputs as {@code gml:ArcString} in GML 3. The
   * feature used has 6 control points and is linearized to about 50 to 130 points depending on the tolerance, with an
   * area of about 440 m2. A parser that connects the control points with straight lines gives a much smaller area.
   * The feature (identificatie G0344.96db69933eb9484786910579fa11715f) has the same fid in JDBC and WFS.
   */
  @ParameterizedTest
  @MethodSource("curvedGeometryLayersProvider")
  void should_linearize_curved_geometry(String layerUrl) throws Exception {
    final String url = apiBasePath + layerUrl;
    MvcResult result = mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", "begroeidterreindeel.79a12591fe5d76bbc61588f37237d203")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features.length()").value(1))
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andReturn();

    String wkt = JsonPath.read(result.getResponse().getContentAsString(), "$.features[0].geometry");
    Geometry geometry = new WKTReader().read(wkt);
    assertEquals("Polygon", geometry.getGeometryType());
    assertTrue(
        geometry.getNumPoints() > 6, "arcs should be linearized, got " + geometry.getNumPoints() + " points");
    assertEquals(440, geometry.getArea(), 5, "area of linearized geometry");
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void get_by_fid_from_wfs() throws Exception {
    // note that this test may break when pdok decides to update the data or the service.
    // you can get the fid by clicking on the Utrecht feature in the map.
    // alternatively this test could be written to use the wfs service to first get Utrecht
    // feature by naam and then do the fid test.
    final String utrecht__fid = StaticTestData.get("utrecht__fid");
    final String url = apiBasePath + provinciesWfs;

    mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", utrecht__fid)
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[0].attributes.geom").isEmpty())
        .andExpect(jsonPath("$.features[0].__fid").value(utrecht__fid))
        .andExpectAll(provinciesWFSResultMatchers());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void get_by_fid_from_wfs_with_geometry() throws Exception {
    // note that this test may break when pdok decides to update the data or the service.
    // you can get the fid by clicking on the Utrecht feature in the map.
    // alternatively this test could be written to use the wfs service to first get Utrecht
    // feature by naam and then do the fid test.
    final String utrecht__fid = StaticTestData.get("utrecht__fid");
    final String url = apiBasePath + provinciesWfs;

    mockMvc.perform(get(url).with(setServletPath(url))
            .param("__fid", utrecht__fid)
            .param("geometryInAttributes", "true")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value("Utrecht"))
        .andExpect(jsonPath("$.features[0].attributes.geom").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").value(utrecht__fid))
        .andExpectAll(provinciesWFSResultMatchers());
  }

  /**
   * request 2 pages of data from a database featuretype.
   *
   * @throws Exception if any
   */
  @ParameterizedTest(
      name =
          "#{index}: should return non-empty feature collections for valid page from database: {0}, featuretype: {1}")
  @MethodSource("databaseArgumentsProvider")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_non_empty_feature_collections_for_valid_pages_from_database(String applayerUrl, int totalCcount)
      throws Exception {
    applayerUrl = apiBasePath + applayerUrl;
    // page 1
    MvcResult result = mockMvc.perform(get(applayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(applayerUrl))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(totalCcount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.columnMetadata").isArray())
        .andExpect(jsonPath("$.columnMetadata").isNotEmpty())
        .andReturn();

    String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> page1Features = JsonPath.read(body, "$.features");
    assertEquals(
        pageSize,
        page1Features.size(),
        () -> "there should be " + pageSize + " features in the list, but was " + page1Features.size());

    // page 2
    result = mockMvc.perform(get(applayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(applayerUrl))
            .param("page", "2"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(totalCcount))
        .andExpect(jsonPath("$.page").value(2))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.columnMetadata").isArray())
        .andExpect(jsonPath("$.columnMetadata").isNotEmpty())
        .andReturn();

    body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> page2Features = JsonPath.read(body, "$.features");
    assertEquals(
        pageSize,
        page2Features.size(),
        () -> "there should be " + pageSize + " features in the list, but was " + page2Features.size());

    // check for duplicates
    page2Features.addAll(page1Features);
    assertEquals(
        2 * pageSize,
        (int) page2Features.stream().distinct().count(),
        "there should be no duplicates in 2 sequential pages");
  }

  @Test
  @DisplayName("should return expected reprojected polygon feature for valid coordinates from database")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_produce_reprojected_features_from_database() throws Exception {

    final double x = 130794;
    final double y = 459169;
    final double distance = 5;
    final double expected1stCoordinate = 128706.7;
    final double expected2ndCoordinate = 461609.5;

    final String expectedFid = "osm_polygon.-310859";
    final String url = apiBasePath + osm_polygonUrlPostgis;

    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", String.valueOf(x))
            .param("y", String.valueOf(y))
            .param("distance", String.valueOf(distance))
            .param("simplify", "true")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").value(expectedFid))
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.boundary").value("administrative"))
        .andReturn();
    String body = result.getResponse().getContentAsString();
    String geometry = JsonPath.read(body, "$.features[0].geometry");
    Geometry g = new WKTReader().read(geometry);
    assertEquals(Polygon.class, g.getClass(), "Did not find expected geometry type");
    assertEquals(
        expected1stCoordinate,
        g.getCoordinate().getX(),
        .9,
        "x coordinate should be close to " + expected1stCoordinate);
    assertEquals(
        expected2ndCoordinate,
        g.getCoordinate().getY(),
        .9,
        "y coordinate should be close to " + expected2ndCoordinate);
  }

  static Stream<Arguments> osmFiltersProvider() {
    return Stream.of(
        Arguments.of(
            "INTERSECTS(way, SRID=28992;POLYGON((129284 461518,129282 460515,130150 461011,129284 461518)))",
            2165,
            5),
        Arguments.of(
            "((name ILIKE 'Maarssen') "
                + "AND INTERSECTS(way, srid=28992;polygon((129284 461518,129282 460515,130150 461011,129284 461518))))",
            1,
            0));
  }

  @ParameterizedTest(name = "#{index}: should return non-empty feature collection for filter: {0} on OSM data")
  @MethodSource("osmFiltersProvider")
  void should_accept_foreign_spatial_and_attribute_filter_and_reproject(String filter, int total, int resultIndex)
      throws Exception {
    final String url = apiBasePath + osm_polygonUrlPostgis;

    final String expectedFid = "osm_polygon.-310859";
    final String expectedName = "Maarssen";
    final double expected1stCoordinate = 128706.7;
    final double expected2ndCoordinate = 461609.9;

    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1")
            .param("simplify", "true")
            .param("geometryInAttributes", "true")
            .param("sortBy", "osm_id")
            .param("filter", filter)
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(total))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpectAll(
            jsonPath("$.features[" + resultIndex + "]").isMap(),
            jsonPath("$.features[" + resultIndex + "]").isNotEmpty(),
            jsonPath("$.features[" + resultIndex + "].__fid").isNotEmpty(),
            jsonPath("$.features[" + resultIndex + "].__fid").value(expectedFid),
            jsonPath("$.features[" + resultIndex + "].geometry").isNotEmpty(),
            jsonPath("$.features[" + resultIndex + "].attributes.boundary")
                .value("administrative"),
            jsonPath("$.features[" + resultIndex + "].attributes.name")
                .value(expectedName))
        .andReturn();

    String body = result.getResponse().getContentAsString();
    String geometry = JsonPath.read(body, "$.features[" + resultIndex + "].geometry");
    Geometry g = new WKTReader().read(geometry);
    assertEquals(Polygon.class, g.getClass(), "Did not find expected geometry type");
    assertEquals(
        expected1stCoordinate, g.getCoordinate().getX(), .9, "x coordinate should be " + expected1stCoordinate);
    assertEquals(
        expected2ndCoordinate, g.getCoordinate().getY(), .9, "y coordinate should be " + expected2ndCoordinate);
  }

  @Test
  @DisplayName("should return expected polygon feature for valid coordinates from WFS")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_produce_feature_from_wfs() throws Exception {
    final double x = 141247;
    final double y = 458118;
    final double distance = 5;
    final double expected1stCoordinate = 167598;
    final double expected2ndCoordinate = 451091;
    final String expectedNaam = "Utrecht";
    final String expectedCode = "26";
    final String expectedFid = StaticTestData.get("utrecht__fid");
    final String url = apiBasePath + provinciesWfs;

    MvcResult result = mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", String.valueOf(x))
            .param("y", String.valueOf(y))
            .param("distance", String.valueOf(distance))
            .param("simplify", "true")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").value(expectedFid))
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.naam").value(expectedNaam))
        .andExpect(jsonPath("$.features[0].attributes.code").value(expectedCode))
        .andExpectAll(provinciesWFSResultMatchers())
        .andReturn();

    String body = result.getResponse().getContentAsString();
    String geometry = JsonPath.read(body, "$.features[0].geometry");
    Geometry g = new WKTReader().read(geometry);
    assertEquals(Polygon.class, g.getClass(), "Did not find expected geometry type");
    assertEquals(
        expected1stCoordinate,
        g.getCoordinate().getX(),
        .9,
        "x coordinate should be close to " + expected1stCoordinate);
    assertEquals(
        expected2ndCoordinate,
        g.getCoordinate().getY(),
        .9,
        "y coordinate should be close to " + expected2ndCoordinate);
  }

  /**
   * request the same page of data from a database featuretype twice and compare.
   *
   * @throws Exception if any
   */
  @ParameterizedTest(
      name = "#{index}: should return same feature collection for same page from database: {0}, featuretype: {1}")
  @MethodSource("databaseArgumentsProvider")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_same_feature_collection_for_same_page_database(String applayerUrl, int totalCount)
      throws Exception {
    applayerUrl = apiBasePath + applayerUrl;

    // page 1
    MvcResult result = mockMvc.perform(get(applayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(applayerUrl))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(totalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.columnMetadata").isArray())
        .andExpect(jsonPath("$.columnMetadata").isNotEmpty())
        .andReturn();

    String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> page1Features = JsonPath.read(body, "$.features");

    // page 1 again
    result = mockMvc.perform(get(applayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(applayerUrl))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(totalCount))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isNotEmpty())
        .andExpect(jsonPath("$.features[0]").isMap())
        .andExpect(jsonPath("$.features[0]").isNotEmpty())
        .andExpect(jsonPath("$.features[0].__fid").isNotEmpty())
        .andExpect(jsonPath("$.features[0].geometry").isEmpty())
        .andExpect(jsonPath("$.columnMetadata").isArray())
        .andExpect(jsonPath("$.columnMetadata").isNotEmpty())
        .andReturn();

    body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> page2Features = JsonPath.read(body, "$.features");

    assertEquals(
        page1Features, page2Features, "2 identical page requests should give two identical lists of features");
  }

  /**
   * request an out-of-range page of data from a database featuretype.
   *
   * @throws Exception if any
   */
  @ParameterizedTest(
      name =
          "#{index}: should return empty feature collection for out of range page from database for layer: {0}")
  @MethodSource("databaseArgumentsProvider")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_empty_feature_collection_for_out_of_range_page_database(String appLayerUrl, int totalCount)
      throws Exception {
    appLayerUrl = apiBasePath + appLayerUrl;
    // request page ...
    int page = (totalCount / pageSize) + 5;
    MvcResult result = mockMvc.perform(get(appLayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(appLayerUrl))
            .param("page", String.valueOf(page)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(totalCount))
        .andExpect(jsonPath("$.page").value(page))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features").isEmpty())
        .andReturn();
    String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    List<Service> features = JsonPath.read(body, "$.features");
    assertEquals(0, features.size(), "there should be 0 features in the list");
  }

  @ParameterizedTest(
      name = "#{index} should return a feature collection for various ECQL filters on appLayer: {0}, filter: {1}")
  @MethodSource("filtersProvider")
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  @DefaultTimeZone("Europe/Amsterdam")
  void filter_test(String appLayerUrl, String filterECQL, int totalCount) throws Exception {
    int listSize = Math.min(pageSize, totalCount);

    appLayerUrl = apiBasePath + appLayerUrl;

    MvcResult result = mockMvc.perform(get(appLayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(appLayerUrl))
            .param("filter", filterECQL)
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.pageSize").value(pageSize))
        .andExpect(jsonPath("$.total").value(totalCount))
        .andExpect(jsonPath("$.features").isArray())
        .andReturn();
    final String body = result.getResponse().getContentAsString();
    logger.trace(body);
    assertNotNull(body, "response body should not be null");
    final List<Service> features = JsonPath.read(body, "$.features");

    assertEquals(listSize, features.size(), () -> "there should be " + listSize + " features in the list");
  }

  @ParameterizedTest(name = "#{index} should return onlyGeometries for {0}, appLayer: {1}")
  @MethodSource("differentFeatureSourcesProvider")
  void only_geometries(String appLayerUrl) throws Exception {

    appLayerUrl = apiBasePath + appLayerUrl;

    mockMvc.perform(get(appLayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(appLayerUrl))
            .param("onlyGeometries", "true")
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes").isEmpty());
  }

  @ParameterizedTest(name = "#{index} should return onlyGeometries for {0}, appLayer: {1}")
  @MethodSource("differentFeatureSourcesProvider")
  void ignore_skip_geometry_output_with_only_geometries(String appLayerUrl) throws Exception {
    appLayerUrl = apiBasePath + appLayerUrl;
    mockMvc.perform(get(appLayerUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(appLayerUrl))
            .param("geometryInAttributes", "true")
            .param("onlyGeometries", "true")
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes").isEmpty());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void only_filter_not_supported() throws Exception {
    final String url = apiBasePath + provinciesWfs;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("filter", "naam=Utrecht"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400))
        .andExpect(jsonPath("$.message").value("Unsupported combination of request parameters"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void given_only_x_or_y_should_error() throws Exception {
    final String url = apiBasePath + wegdeelUrlSqlserver;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "3"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400));

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("y", "3"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void given_distance_not_greater_than_zero() throws Exception {
    final String url = apiBasePath + wegdeelUrlSqlserver;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "3")
            .param("y", "3")
            .param("distance", "0"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400))
        .andExpect(jsonPath("$.message").value("Buffer distance must be greater than 0"));

    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("x", "3")
            .param("y", "3")
            .param("distance", "-1"))
        .andExpect(status().is4xxClientError())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400))
        .andExpect(jsonPath("$.message").value("Buffer distance must be greater than 0"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_error_when_calling_with_nonexistent_app_id() throws Exception {
    final String url = apiBasePath + "/app/400/layer/1/features";
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON).with(setServletPath(url)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_not_find_when_called_without_app_id() throws Exception {
    final String url = apiBasePath + "/app/layer/features";
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON).with(setServletPath(url)))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_send_401_when_access_denied() throws Exception {
    final String url =
        apiBasePath + "/app/secured/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied/features";
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(401))
        .andExpect(jsonPath("$.url").value("/login"));
  }

  /**
   * The layer is only readable with the credentials of the feature source. GeoTools fetches the schema of a WFS 2.0.0
   * GetFeature response itself, without credentials unless configured otherwise (HTM-2487).
   */
  @Test
  @WithMockUser(username = "foo")
  void should_read_features_from_secured_wfs_2_0_0() throws Exception {
    final String url = apiBasePath + layerKastSecuredWfs20 + controllerPath;
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(72))
        .andExpect(jsonPath("$.features.length()").value(pageSize))
        .andExpect(jsonPath("$.features[0].attributes.identificatie").isNotEmpty());
  }

  @Test
  void should_send_403_for_layer_proxied_with_auth_in_public_app() throws Exception {
    final String url = apiBasePath + layerProxiedWithAuthInPublicApp + "/features";
    mockMvc.perform(get(url).accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(url))
            .param("page", "1"))
        .andExpect(status().isForbidden());
  }

  /**
   * Only geometries has no sort order. GeoTools then adds {@code NATURAL_ORDER} when paging, which a WFS 1.1.0 client
   * sends to the server as a {@code SortProperty} without a {@code PropertyName}, which MapServer (and GeoServer)
   * reject (HTM-2405). This is used by snapping and the spatial filter.
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_return_only_geometries_with_wfs_1_1_0() throws Exception {
    final String url = apiBasePath + gemeentegebiedUrlWfs11;
    mockMvc.perform(get(url).with(setServletPath(url))
            .param("page", "1")
            .param("onlyGeometries", "true")
            .param("simplify", "false")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features.length()").value(pageSize))
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty());
  }

  /**
   * A WFS 1.x has no offset, GeoTools only sends MAXFEATURES, so a next page would be empty. Return an error instead
   * (HTM-2330).
   */
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  void should_not_return_next_page_with_wfs_1_1_0() throws Exception {
    final String url = apiBasePath + gemeentegebiedUrlWfs11;
    mockMvc.perform(get(url).with(setServletPath(url)).param("page", "1").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features.length()").value(pageSize));
    mockMvc.perform(get(url).with(setServletPath(url)).param("page", "2").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message")
                .value(
                    "Paging is not supported for this WFS version, only the first page can be retrieved. Use WFS 2.0.0"));
  }

  /**
   * Test that the expected feature from the EPSG:3857 OSM data can be retrieved through the EPSG:3034 "europe" app.
   *
   * @throws Exception if any
   */
  @Test
  void should_return_expected_osm_feature_in_3034_app() throws Exception {
    final String url = apiBasePath + "/app/europe/layer/lyr:snapshot-geoserver:postgis:osm_polygon/features";
    mockMvc.perform(get(url).with(setServletPath(url))
            .param("page", "1")
            .param("x", "3672632")
            .param("y", "2828153")
            .param("distance", "10")
            .accept(MediaType.APPLICATION_JSON))
        .andDo(print())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes.name").value("Maarssen"))
        .andExpect(jsonPath("$.features[0].attributes.boundary").value("administrative"));
  }
}
