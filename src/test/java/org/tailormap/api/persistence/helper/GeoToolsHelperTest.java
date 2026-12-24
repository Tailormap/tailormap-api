/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.stream.Stream;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.referencing.CRS;
import org.geotools.referencing.util.CRSUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.tailormap.api.geotools.TransformationUtil;
import org.tailormap.api.persistence.json.Bounds;

class GeoToolsHelperTest {

  static Stream<Arguments> crses() {
    return Stream.of(
        // Axes: Easting, Northing (x,y). Directions: east, north
        arguments(
            "EPSG:28992",
            CRS.AxisOrder.EAST_NORTH,
            new Bounds().minx(634d).miny(306594d).maxx(284300d).maxy(636981d),
            "m"),
        arguments(
            "EPSG:3857",
            CRS.AxisOrder.EAST_NORTH,
            new Bounds()
                .minx(-20037508.3)
                .miny(-20048966.1)
                .maxx(20037508.3)
                .maxy(20048966.1),
            "m"),
        // Axes: Northing, Easting (N,E). Directions: north, east
        arguments(
            "EPSG:4326",
            CRS.AxisOrder.NORTH_EAST,
            new Bounds().minx(-180d).miny(-90d).maxx(180d).maxy(90d),
            "deg"),
        arguments(
            "EPSG:3034",
            CRS.AxisOrder.NORTH_EAST,
            new Bounds()
                .minx(-587060d)
                .miny(-207470d)
                .maxx(7600887d)
                .maxy(6860717d),
            "m"));
  }

  @ParameterizedTest(name = "{index} => {0}")
  @MethodSource("crses")
  void testBoundsFromCRSEnvelope(String crsString, CRS.AxisOrder axisOrder, Bounds bounds, String uom)
      throws Exception {

    CoordinateReferenceSystem crs = TransformationUtil.decode(crsString);

    assertEquals(uom, CRSUtilities.getUnit(crs.getCoordinateSystem()).toString());

    assertEquals(axisOrder, CRS.getAxisOrder(crs, false));

    Bounds actualBounds = GeoToolsHelper.fromCRS(crs);
    assertNotNull(actualBounds);
    assertEquals(bounds.getMinx(), actualBounds.getMinx(), 1d);
    assertEquals(bounds.getMiny(), actualBounds.getMiny(), 1d);
    assertEquals(bounds.getMaxx(), actualBounds.getMaxx(), 1d);
    assertEquals(bounds.getMaxy(), actualBounds.getMaxy(), 1d);
  }

  @ParameterizedTest(name = "{index} => {0}")
  @MethodSource("crses")
  void decode_longitude_first_puts_easting_first(String crsString) throws Exception {
    assertEquals(
        CRS.AxisOrder.EAST_NORTH, CRS.getAxisOrder(TransformationUtil.decodeLongitudeFirst(crsString), false));
  }

  @ParameterizedTest(name = "{index} => {0}")
  @MethodSource("crses")
  void crs_to_string_returns_epsg_code(String crsString) throws Exception {
    assertEquals(crsString, GeoToolsHelper.crsToString(TransformationUtil.decode(crsString)));
    assertEquals(crsString, GeoToolsHelper.crsToString(TransformationUtil.decodeLongitudeFirst(crsString)));
  }

  @ParameterizedTest(name = "{index} => {0}")
  @MethodSource("crses")
  void crs_to_string_returns_epsg_code_for_crs_without_identifier(String crsString) throws Exception {
    assertEquals(
        crsString,
        GeoToolsHelper.crsToString(withoutIdentifiers(TransformationUtil.decodeLongitudeFirst(crsString))));
  }

  @Test
  void crs_to_string_returns_epsg_code_for_crs84() throws Exception {
    assertEquals("EPSG:4326", GeoToolsHelper.crsToString(TransformationUtil.decode("CRS:84")));
  }

  @Test
  void crs_to_string_returns_null_without_epsg_equivalent() throws Exception {
    String wkt = withoutIdentifiers(TransformationUtil.decodeLongitudeFirst("EPSG:28992"))
        .toWKT()
        .replace("155000.0", "155123.0");
    assertNull(GeoToolsHelper.crsToString(CRS.parseWKT(wkt)));
    assertNull(GeoToolsHelper.crsToString(null));
  }

  private static CoordinateReferenceSystem withoutIdentifiers(CoordinateReferenceSystem crs) throws Exception {
    return CRS.parseWKT(crs.toWKT().replaceAll(",\\s*AUTHORITY\\[[^]]*]", ""));
  }
}
