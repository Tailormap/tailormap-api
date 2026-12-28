/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.processing;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.geometry.jts.WKTReader2;
import org.geotools.referencing.CRS;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.Stopwatch;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.util.GeometricShapeFactory;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.geotools.TransformationUtil;

class GeometryProcessorTest extends StaticTestData {

  @Stopwatch
  @Test
  void simplify_point() throws ParseException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpointWkt"));
    assertEquals(
        testData.getProperty("RDpointWkt"),
        GeometryProcessor.processGeometry(p, true, true, null),
        "simplified geometry should match");
  }

  @Test
  void do_not_simplify_point() throws ParseException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpointWkt"));
    assertEquals(
        testData.getProperty("RDpointWkt"),
        GeometryProcessor.processGeometry(p, false, true, null),
        "simplified geometry should match");
  }

  @Stopwatch
  @Test
  void reproject_point() throws ParseException, FactoryException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpointWkt"));
    MathTransform transform = CRS.findMathTransform(
        TransformationUtil.decodeLongitudeFirst("EPSG:28992"),
        TransformationUtil.decodeLongitudeFirst("EPSG:4326"),
        true);

    final Geometry reprojected = new WKTReader2().read(GeometryProcessor.processGeometry(p, true, true, transform));
    final Geometry expected = new WKTReader2().read(testData.getProperty("WGS84pointWkt"));
    assertEquals(
        expected.getCoordinate().getX(),
        reprojected.getCoordinate().getX(),
        .1,
        "X-coord of simplified, reprojected geometry should match");
    assertEquals(
        expected.getCoordinate().getY(),
        reprojected.getCoordinate().getY(),
        .1,
        "Y-coord of simplified, reprojected geometry should match");
  }

  @Stopwatch
  @Test
  void transform_point() throws ParseException, FactoryException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpointWkt"));
    MathTransform transform = CRS.findMathTransform(
        TransformationUtil.decodeLongitudeFirst("EPSG:28992"),
        TransformationUtil.decodeLongitudeFirst("EPSG:4326"),
        true);

    final Geometry reprojected = GeometryProcessor.transformGeometry(p, transform);
    final Geometry expected = new WKTReader2().read(testData.getProperty("WGS84pointWkt"));
    assertEquals(
        expected.getCoordinate().getX(),
        reprojected.getCoordinate().getX(),
        .1,
        "X-coord of simplified, reprojected geometry should match");
    assertEquals(
        expected.getCoordinate().getY(),
        reprojected.getCoordinate().getY(),
        .1,
        "Y-coord of simplified, reprojected geometry should match");
  }

  @Stopwatch
  @Test
  void simplify_polygon() throws ParseException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpolygonWkt"));
    final String simplified = GeometryProcessor.processGeometry(p, true, true, null);
    assertNotEquals(testData.getProperty("RDpolygonWkt"), simplified, "simplified geometry should not match");

    final Geometry p2 = new WKTReader2().read(simplified);
    assertTrue(p.overlaps(p2), "source polygon should overlap simplified");
    assertThat(
        "intersection area should be about 99% of original",
        100 * p2.intersection(p).getArea() / p.getArea(), closeTo(99, 1d));
  }

  @Test
  void do_not_simplify_polygon() throws ParseException {
    final Geometry p = new WKTReader2().read(testData.getProperty("RDpolygonWkt"));
    assertEquals(
        testData.getProperty("RDpolygonWkt"),
        GeometryProcessor.processGeometry(p, false, true, null),
        "simplified geometry does not match");
  }

  @Test
  void linearize_curve_polygon_unsimplified() throws ParseException {
    final Geometry c = new WKTReader2().read(testData.getProperty("curvePolygon"));
    assertEquals(
        testData.getProperty("curvePolygonLinearized"),
        GeometryProcessor.processGeometry(c, false, true, null),
        "geometry should be linearized");
  }

  @Test
  void do_not_simplify_multi_polygon() throws ParseException {
    final Geometry p = new WKTReader2().read(testData.getProperty("multiPolygon"));
    assertEquals(
        testData.getProperty("multiPolygon"),
        GeometryProcessor.processGeometry(p, false, true, null),
        "geometry should be the same");
  }

  @Test
  void process_linear_ring() throws ParseException {
    final Geometry ring = new WKTReader2().read(testData.getProperty("linearRing"));
    assertEquals(
        testData.getProperty("lineString"),
        GeometryProcessor.processGeometry(ring, false, true, null),
        "geometry does not match");
  }

  @Test
  void wkt_input_output() {
    assertEquals(
        testData.getProperty("RDpointWkt"),
        GeometryProcessor.geometryToWKT(GeometryProcessor.wktToGeometry(testData.getProperty("RDpointWkt"))));
  }

  @Test
  void geometry_to_wkt_linearizes_curve_polygon() {
    assertEquals(
        testData.getProperty("curvePolygonLinearized"),
        GeometryProcessor.geometryToWKT(GeometryProcessor.wktToGeometry(testData.getProperty("curvePolygon"))),
        "geometry should be linearized");
  }

  @Test
  void geometry_to_wkt_same_as_processed_geometry_for_multi_surface() throws ParseException {
    final Geometry multiSurface = new WKTReader2()
        .read(testData.getProperty("multiPolygon").replaceFirst("^MULTIPOLYGON", "MULTISURFACE"));
    assertEquals(testData.getProperty("multiPolygon"), GeometryProcessor.geometryToWKT(multiSurface));
    assertEquals(
        GeometryProcessor.processGeometry(multiSurface, false, true, null),
        GeometryProcessor.geometryToWKT(multiSurface));
  }

  @Test
  void should_simplify_polygon_in_degrees_relative_to_its_size() throws ParseException {
    // a circle of about 4 km in WGS84 degrees, with too many coordinates
    GeometricShapeFactory shapeFactory = new GeometricShapeFactory();
    shapeFactory.setCentre(new Coordinate(5.1, 52.1));
    shapeFactory.setSize(0.04);
    shapeFactory.setNumPoints(2000);
    final Geometry circle = shapeFactory.createCircle();

    final Geometry simplified = new WKTReader2().read(GeometryProcessor.processGeometry(circle, true, true, null));
    assertThat(simplified.getNumPoints(), lessThanOrEqualTo(600));
    assertThat(
        "intersection area should be about the area of the original",
        simplified.intersection(circle).getArea() / circle.getArea(),
        closeTo(1, 0.01));
  }

  @Test
  void should_keep_geometry_simplified_in_the_last_step() throws ParseException {
    // a zigzag line 100000 long with a peak-to-peak amplitude of 400, so only the last step (a tolerance of 1/100
    // of
    // the size) removes the zigzag
    Coordinate[] coordinates = new Coordinate[1001];
    for (int i = 0; i < coordinates.length; i++) {
      coordinates[i] = new Coordinate(i * 100.0, i % 2 == 0 ? 200 : -200);
    }
    final Geometry zigzag = new GeometryFactory().createLineString(coordinates);

    final Geometry simplified = new WKTReader2().read(GeometryProcessor.processGeometry(zigzag, true, true, null));
    assertEquals(Geometry.TYPENAME_LINESTRING, simplified.getGeometryType(), "should not be the bounding box");
    assertThat(simplified.getNumPoints(), lessThanOrEqualTo(600));
  }
}
