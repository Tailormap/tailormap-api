/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.processing;

import jakarta.validation.constraints.NotNull;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.geometry.jts.JTS;
import org.geotools.geometry.jts.WKTReader2;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKTConstants;
import org.locationtech.jts.io.WKTWriter;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Utility functions on feature geometries.
 *
 * @author mprins
 * @since 0.1
 */
public final class GeometryProcessor {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  /** The maximum size of simplified WKT: 2 MB is the default Tomcat max POST size. */
  private static final int MAX_SIMPLIFIED_WKT_BYTES = 2 * 1024 * 1024 - 100 * 1024;

  private static final int MAX_SIMPLIFIED_COORDINATES = 600;

  private GeometryProcessor() {}

  /**
   * process the geometry into a (optionally simplified) string representation.
   *
   * @param geometry An object representing a geometry
   * @param simplifyGeometry set to {@code true} to simplify
   * @param transform the transformation that should be applied to the geometry, can be {@code null}
   * @return the string representation of the argument - normally WKT, optionally simplified or {@code null} when the
   *     given geometry was {@code null}
   */
  @NotNull public static String processGeometry(
      Object geometry,
      @NotNull final Boolean simplifyGeometry,
      @NotNull Boolean linearizeGeomToWKT,
      MathTransform transform) {
    if (null == geometry) {
      return null;
    }
    if (Geometry.class.isAssignableFrom(geometry.getClass())) {
      if (null != transform) {
        geometry = transformGeometry((Geometry) geometry, transform);
      }
      if (simplifyGeometry) {
        return simplify((Geometry) geometry);
      }
      if (linearizeGeomToWKT) {
        return linearizeGeomToWKT((Geometry) geometry);
      }
    }
    // cannot cast to JTS geom
    return geometry.toString();
  }

  public static Geometry transformGeometry(@NotNull Geometry geometry, MathTransform transform) {
    if (null == transform) {
      return geometry;
    }
    try {
      return JTS.transform(geometry, transform);
    } catch (TransformException e) {
      logger.error("Failed to transform geometry", e);
    }
    return geometry;
  }

  public static Envelope transformEnvelope(@NotNull Envelope envelope, MathTransform transform) {
    if (null == transform) {
      return envelope;
    }
    try {
      return JTS.transform(envelope, transform);
    } catch (TransformException e) {
      logger.error("Failed to transform envelope", e);
    }
    return envelope;
  }

  private static String linearizeGeomToWKT(Geometry geometry) {
    // return linearized WKT
    final WKTWriter writer = new WKTWriter(2);
    String wkt = writer.write(geometry);
    // LINEARRING is non-standard WKT, but the JTS WKTWriter will write it anyway!
    if (wkt.startsWith(WKTConstants.LINEARRING)) {
      wkt = WKTConstants.LINESTRING + wkt.substring(WKTConstants.LINEARRING.length());
    }
    return wkt;
  }

  /**
   * Simplifies given geometry to reduce (transfer) size. The distance tolerance is relative to the size of the
   * geometry, so it works the same for any unit of the CRS: start off with 1/100000 of the size and multiply by 10
   * each step, max 4 steps, so [1/100000, 1/10000, 1/1000, 1/100]. If the geometry is still too large, bail out and
   * use the bbox.
   *
   * @param geom geometry to simplify
   * @return simplified geometry as WKT string
   */
  @NotNull private static String simplify(@NotNull Geometry geom) {
    final Geometry bbox = geom.getEnvelope();
    final Envelope envelope = geom.getEnvelopeInternal();
    final GeometryPrecisionReducer gpr = new GeometryPrecisionReducer(new PrecisionModel(geom.getPrecisionModel()));
    geom = reducePrecision(gpr, geom);

    double distanceTolerance = Math.max(envelope.getWidth(), envelope.getHeight()) / 100_000;
    for (int step = 0; step < 4 && isTooLargeToSend(geom); step++) {
      logger.debug("Simplify selected feature geometry with distance of: {}", distanceTolerance);
      geom = reducePrecision(gpr, TopologyPreservingSimplifier.simplify(geom, distanceTolerance));
      distanceTolerance = 10 * distanceTolerance;
    }

    if (isTooLargeToSend(geom)) {
      logger.debug("Maximum number of simplify cycles reached, returning bounding box instead");
      return bbox.toText();
    }
    return linearizeGeomToWKT(geom);
  }

  private static boolean isTooLargeToSend(Geometry geom) {
    return geom.getNumPoints() > MAX_SIMPLIFIED_COORDINATES
        || geom.toText().getBytes(StandardCharsets.UTF_8).length > MAX_SIMPLIFIED_WKT_BYTES;
  }

  private static Geometry reducePrecision(GeometryPrecisionReducer gpr, Geometry geom) {
    try {
      return gpr.reduce(geom);
    } catch (IllegalArgumentException e) {
      logger.error("Failed to reduce geometry precision", e);
      return geom;
    }
  }

  /**
   * Write a geometry as linearized WKT, the same way as the feature geometry from {@link #processGeometry(Object,
   * Boolean, Boolean, MathTransform)}. Curved geometries such as a MULTISURFACE are written as their linear type
   * (MULTIPOLYGON), which clients such as OpenLayers can parse.
   *
   * @param geom the geometry
   * @return linearized WKT
   */
  public static String geometryToWKT(@NotNull Geometry geom) {
    return linearizeGeomToWKT(geom);
  }

  public static Geometry wktToGeometry(String wkt) {
    if (null != wkt && wkt.length() > 1) {
      WKTReader2 reader = new WKTReader2();
      try {
        return reader.read(wkt);
      } catch (ParseException e) {
        return null;
      }
    }
    return null;
  }
}
