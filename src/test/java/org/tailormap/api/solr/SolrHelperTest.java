/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.solr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.request.SolrQuery;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.locationtech.jts.geom.Geometry;
import org.mockito.ArgumentCaptor;
import org.tailormap.api.geotools.TransformationUtil;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.geotools.processing.GeometryProcessor;
import org.tailormap.api.persistence.SearchIndex;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.viewer.model.SearchResponse;

class SolrHelperTest {

  @Test
  void find_in_index_transforms_spatial_query_and_result_geometry() throws Exception {
    SolrClient solrClient = mock(SolrClient.class);
    QueryResponse queryResponse = mock(QueryResponse.class);

    String sourceGeometryWkt = "POINT (3.7651071548461914 51.742008209228516)";

    SolrDocument document = new SolrDocument();
    document.setField("fid", "lgstations.108");
    document.setField("displayFields", List.of("Jan van Renesseweg"));
    document.setField("sourceGeometry", sourceGeometryWkt);

    SolrDocumentList documents = new SolrDocumentList();
    documents.add(document);
    documents.setNumFound(1);
    documents.setStart(0);

    when(queryResponse.getResults()).thenReturn(documents);
    when(solrClient.query(any(SolrQuery.class))).thenReturn(queryResponse);

    SearchIndex searchIndex =
        new SearchIndex().setId(7L).setName("Reddingposten").setSourceCrs("EPSG:4326");

    Geometry sourcePoint = GeometryProcessor.wktToGeometry(sourceGeometryWkt);
    assertNotNull(sourcePoint);

    /*
     * Known EPSG:3857 coordinates for longitude 3.7651071548461914,
     * latitude 51.742008209228516. Keep these values independent from
     * TransformationUtil so axis-order regressions are detected.
     */
    String applicationPoint = "419129.8112595891 6753610.983561384";
    Geometry applicationPointGeometry = GeometryProcessor.wktToGeometry("POINT (" + applicationPoint + ")");
    assertNotNull(applicationPointGeometry);

    double distance = 0.005;

    SearchResponse response;
    try (SolrHelper solrHelper = new SolrHelper(solrClient)) {
      response = solrHelper.findInIndex(searchIndex, "*", null, applicationPoint, distance, 0, 10, "EPSG:3857");
    }

    ArgumentCaptor<SolrQuery> queryCaptor = ArgumentCaptor.forClass(SolrQuery.class);
    verify(solrClient).query(queryCaptor.capture());

    SolrQuery sentQuery = queryCaptor.getValue();

    /*
     * The point supplied by the application must be transformed to WGS 84
     * before it is sent to Solr.
     */
    String transformedPoint = sentQuery.get("pt");
    assertNotNull(transformedPoint);

    Geometry transformedPointGeometry = GeometryProcessor.wktToGeometry("POINT (" + transformedPoint + ")");

    assertNotNull(transformedPointGeometry);
    assertEquals(sourcePoint.getCoordinate().x, transformedPointGeometry.getCoordinate().x, 0.000001);
    assertEquals(sourcePoint.getCoordinate().y, transformedPointGeometry.getCoordinate().y, 0.000001);

    /*
     * Solr distance is already expressed in its configured distance unit and
     * must not be transformed together with the point coordinates.
     */
    assertEquals("0.005", sentQuery.get("d"));

    assertEquals(1, response.getDocuments().size());

    String geometry = response.getDocuments().getFirst().getGeometry();
    assertNotNull(geometry);

    /*
     * The source geometry stored in Solr uses the source CRS. The geometry returned by
     * the API must use the application CRS.
     */
    Geometry transformedGeometry = GeometryProcessor.wktToGeometry(geometry);
    assertNotNull(transformedGeometry);

    assertEquals(applicationPointGeometry.getCoordinate().x, transformedGeometry.getCoordinate().x, 0.001);
    assertEquals(applicationPointGeometry.getCoordinate().y, transformedGeometry.getCoordinate().y, 0.001);
  }

  @Test
  void find_in_index_does_not_transform_when_source_and_application_crs_are_equal() throws Exception {
    SolrClient solrClient = mock(SolrClient.class);
    QueryResponse queryResponse = mock(QueryResponse.class);

    String geometryWkt = "POINT (3.7651071548461914 51.742008209228516)";

    SolrDocument document = new SolrDocument();
    document.setField("fid", "lgstations.108");
    document.setField("displayFields", List.of("Jan van Renesseweg"));
    document.setField("sourceGeometry", geometryWkt);

    SolrDocumentList documents = new SolrDocumentList();
    documents.add(document);
    documents.setNumFound(1);
    documents.setStart(0);

    when(queryResponse.getResults()).thenReturn(documents);
    when(solrClient.query(any(SolrQuery.class))).thenReturn(queryResponse);

    SearchIndex searchIndex =
        new SearchIndex().setId(7L).setName("Reddingposten").setSourceCrs("EPSG:4326");

    String point = "3.7651071548461914 51.742008209228516";
    double distance = 0.005;

    SearchResponse response;
    try (SolrHelper solrHelper = new SolrHelper(solrClient)) {
      response = solrHelper.findInIndex(searchIndex, "*", null, point, distance, 0, 10, "EPSG:4326");
    }

    ArgumentCaptor<SolrQuery> queryCaptor = ArgumentCaptor.forClass(SolrQuery.class);
    verify(solrClient).query(queryCaptor.capture());

    SolrQuery sentQuery = queryCaptor.getValue();

    assertEquals(point, sentQuery.get("pt"));
    assertEquals("0.005", sentQuery.get("d"));

    assertEquals(1, response.getDocuments().size());
    assertEquals(geometryWkt, response.getDocuments().getFirst().getGeometry());
  }

  @Test
  void find_in_index_without_source_crs_does_not_transform_result_geometry() throws Exception {
    SolrClient solrClient = mock(SolrClient.class);
    QueryResponse queryResponse = mock(QueryResponse.class);

    String geometryWkt = "POINT (3.7651071548461914 51.742008209228516)";

    SolrDocument document = new SolrDocument();
    document.setField("fid", "lgstations.108");
    document.setField("displayFields", List.of("Jan van Renesseweg"));
    document.setField("sourceGeometry", geometryWkt);

    SolrDocumentList documents = new SolrDocumentList();
    documents.add(document);
    documents.setNumFound(1);
    documents.setStart(0);

    when(queryResponse.getResults()).thenReturn(documents);
    when(solrClient.query(any(SolrQuery.class))).thenReturn(queryResponse);

    // the source CRS is null when it has no EPSG code
    SearchIndex searchIndex = new SearchIndex().setId(7L).setName("Index without source CRS");

    String point = "419129.8112595891 6753610.983561384";
    double distance = 0.005;

    SearchResponse response;
    try (SolrHelper solrHelper = new SolrHelper(solrClient)) {
      response = solrHelper.findInIndex(searchIndex, "*", null, point, distance, 0, 10, "EPSG:3857");
    }

    ArgumentCaptor<SolrQuery> queryCaptor = ArgumentCaptor.forClass(SolrQuery.class);
    verify(solrClient).query(queryCaptor.capture());

    SolrQuery sentQuery = queryCaptor.getValue();

    Geometry sentPoint = GeometryProcessor.wktToGeometry("POINT (" + sentQuery.get("pt") + ")");
    assertNotNull(sentPoint);
    assertEquals(3.7651071548461914, sentPoint.getCoordinate().x, 0.000001);
    assertEquals(51.742008209228516, sentPoint.getCoordinate().y, 0.000001);
    assertEquals("0.005", sentQuery.get("d"));

    assertEquals(1, response.getDocuments().size());
    assertEquals(geometryWkt, response.getDocuments().getFirst().getGeometry());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "abc", "1", "52,5", "NaN NaN", "500 100"})
  void should_reject_invalid_search_point(String point) throws Exception {
    SearchIndex searchIndex = new SearchIndex().setId(7L).setName("Index").setSourceCrs("EPSG:4326");
    try (SolrHelper solrHelper = new SolrHelper(mock(SolrClient.class))) {
      SolrException e = assertThrows(
          SolrException.class,
          () -> solrHelper.findInIndex(searchIndex, "*", null, point, 1d, 0, 10, "EPSG:4326"));
      assertEquals(SolrException.ErrorCode.BAD_REQUEST.code, e.code());
    }
  }

  @ParameterizedTest
  @CsvSource({
    // Projected in meters, meters with northing first in the authority definition, US survey feet and degrees
    "EPSG:28992, POINT (155000 463000), 5.387, 52.155",
    "EPSG:3034, POINT (4000000 2800000), 10, 52.0",
    "EPSG:2263, POINT (984250 0), -74.0, 40.166",
    "EPSG:4258, POINT (5 52), 5, 52",
    // No datum shift to WGS 84 is known, so the transformation must be lenient
    "EPSG:4608, POINT (-80 45), -80, 45"
  })
  void should_transform_geometry_to_wgs84(String crs, String wkt, double lon, double lat) throws Exception {
    Geometry result = GeometryProcessor.wktToGeometry(
        SolrHelper.toWgs84Wkt(wkt, TransformationUtil.getTransformationToWgs84(crs)));
    assertNotNull(result);
    assertEquals(lon, result.getCoordinate().x, 0.01);
    assertEquals(lat, result.getCoordinate().y, 0.5);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      value = {
        "EPSG:4326;POINT (185 52)",
        "EPSG:4326;LINESTRING (5 52, 5 95)",
        "EPSG:4326;LINESTRING (5 52, NaN NaN)"
      })
  void should_not_return_wgs84_geometry_out_of_bounds(String crs, String wkt) throws Exception {
    assertNull(SolrHelper.toWgs84Wkt(wkt, TransformationUtil.getTransformationToWgs84(crs)));
  }

  @Test
  void should_not_index_when_solr_schema_is_outdated() throws Exception {
    SolrClient solrClient = mock(SolrClient.class);
    // Any field type that is asked for exists, so also the outdated one
    NamedList<Object> fieldTypeResponse = new NamedList<>();
    fieldTypeResponse.add(
        "fieldType", new NamedList<>(Map.of("name", "tm_geometry_rpt", "class", "solr.StrField")));
    when(solrClient.request(any(SolrRequest.class), any())).thenReturn(fieldTypeResponse);

    try (SolrHelper solrHelper = new SolrHelper(solrClient)) {
      SolrServerException e = assertThrows(
          SolrServerException.class,
          () -> solrHelper.addFeatureTypeIndex(
              new SearchIndex().setId(7L),
              new TMFeatureType(),
              mock(FeatureSourceFactoryHelper.class),
              mock(SearchIndexRepository.class)));
      assertTrue(e.getMessage().contains("schema is outdated"));
    }
  }
}
