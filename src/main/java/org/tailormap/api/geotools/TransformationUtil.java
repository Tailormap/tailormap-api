/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import java.lang.invoke.MethodHandles;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterVisitor;
import org.geotools.api.filter.spatial.Intersects;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.filter.LiteralExpressionImpl;
import org.geotools.filter.spatial.IntersectsImpl;
import org.geotools.filter.visitor.DefaultFilterVisitor;
import org.geotools.geometry.jts.JTS;
import org.geotools.geometry.jts.WKTReader2;
import org.geotools.referencing.CRS;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.ParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.tailormap.api.persistence.Application;

public class TransformationUtil {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private static final WKTReader2 wktReader = new WKTReader2();

  private TransformationUtil() {
    // utility class
  }

  /**
   * Decode a CRS with the axis order of its authority (e.g. northing first for EPSG:3034 and latitude first for
   * EPSG:4326), unless longitude first is forced using the GeoTools property
   * {@code FORCE_LONGITUDE_FIRST_AXIS_ORDER}. Use this to describe a CRS to the viewer (WKT, bounds): the viewer
   * needs the axis order of the authority for WMS 1.3.0 requests. Use {@link #decodeLongitudeFirst(String)} to
   * transform geometries.
   */
  @SuppressWarnings("PMD.UseTransformationUtil")
  @NonNull public static CoordinateReferenceSystem decode(@NonNull String crs) throws FactoryException {
    return CRS.decode(crs);
  }

  /**
   * Decode a CRS with easting or longitude as the first axis, the axis order of JTS geometries (x, y). Use this for
   * transformations of geometries.
   */
  @SuppressWarnings("PMD.UseTransformationUtil")
  @NonNull public static CoordinateReferenceSystem decodeLongitudeFirst(@NonNull String crs) throws FactoryException {
    return CRS.decode(crs, true);
  }

  /**
   * Get the numeric SRID from a CRS code.
   *
   * @param crsCode a CRS code such as {@code EPSG:28992}, or only the number
   * @return the SRID, e.g. {@code 28992}, or {@code null} when the code does not end with a number
   */
  @Nullable public static Integer toSrid(@NonNull String crsCode) {
    try {
      return Integer.valueOf(crsCode.substring(crsCode.lastIndexOf(':') + 1));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /**
   * Check whether two CRS codes are for the same CRS, ignoring differences in how the code is written and in axis
   * order.
   *
   * @return {@code true} when both codes can be decoded to the same CRS, {@code false} otherwise
   */
  public static boolean isSameCrs(@Nullable String crsCode1, @Nullable String crsCode2) {
    if (crsCode1 == null || crsCode2 == null) {
      return false;
    }
    try {
      return CRS.equalsIgnoreMetadata(decodeLongitudeFirst(crsCode1), decodeLongitudeFirst(crsCode2));
    } catch (FactoryException e) {
      logger.warn("Cannot compare CRS \"{}\" with \"{}\": {}", crsCode1, crsCode2, e.getMessage());
      return false;
    }
  }

  @Nullable public static MathTransform getTransformation(@NonNull String sourceCrs, @NonNull String targetCrs)
      throws FactoryException {
    final CoordinateReferenceSystem sourceCRS = decodeLongitudeFirst(sourceCrs);
    final CoordinateReferenceSystem targetCRS = decodeLongitudeFirst(targetCrs);

    return getTransformation(sourceCRS, targetCRS);
  }

  @Nullable public static MathTransform getTransformation(
      @NonNull CoordinateReferenceSystem sourceCrs, @NonNull CoordinateReferenceSystem targetCrs)
      throws FactoryException {
    if (!CRS.isEquivalent(sourceCrs, targetCrs)) {
      return CRS.findMathTransform(sourceCrs, targetCrs);
    }

    return null;
  }

  /**
   * Get a transformation to WGS 84, longitude first. This is lenient: when no datum shift is known for the CRS it is
   * ignored, so locations may be off by tens to hundreds of meters.
   */
  @NonNull public static MathTransform getTransformationToWgs84(@NonNull String sourceCrs) throws FactoryException {
    return CRS.findMathTransform(decodeLongitudeFirst(sourceCrs), decodeLongitudeFirst("EPSG:4326"), true);
  }

  /**
   * Determine whether we need to transform geometries to the application CRS. Note that this uses the "default
   * geometry" attribute of the feature source, in cases where a feature source has multiple geometry attributes (with
   * possibly different CRSs) or heterogeneous CRSs across a single geometry attribute this may not be accurate.
   *
   * @param application the referenced application
   * @param simpleFeatureSource the feature source used in the application
   * @return {@code null} when no transform is required and a valid transform otherwise
   * @throws FactoryException when the CRS cannot be decoded
   */
  @Nullable public static MathTransform getTransformationToApplication(
      @NonNull Application application, @NonNull SimpleFeatureSource simpleFeatureSource)
      throws FactoryException {
    // this is the CRS of the "default geometry" attribute
    final CoordinateReferenceSystem dataSourceCRS =
        simpleFeatureSource.getSchema().getCoordinateReferenceSystem();
    final CoordinateReferenceSystem appCRS = decodeLongitudeFirst(application.getCrs());
    return getTransformation(dataSourceCRS, appCRS);
  }

  /**
   * Determine whether we need to transform geometry to data source crs. Note that this uses the "default geometry"
   * attribute of the feature source, in cases where a feature source has multiple geometry attributes (with possibly
   * different CRSs) or heterogeneous CRSs across a single geometry attribute this may not be accurate.
   *
   * @param application the referenced application
   * @param simpleFeatureSource the feature source used in the application
   * @return {@code null} when no transform is required and a valid transform otherwise
   * @throws FactoryException when the CRS cannot be decoded
   */
  @Nullable public static MathTransform getTransformationToDataSource(
      @NonNull Application application, @NonNull SimpleFeatureSource simpleFeatureSource)
      throws FactoryException {
    final CoordinateReferenceSystem appCRS = decodeLongitudeFirst(application.getCrs());
    // this is the CRS of the "default geometry" attribute
    final CoordinateReferenceSystem dataSourceCRS =
        simpleFeatureSource.getSchema().getCoordinateReferenceSystem();
    return getTransformation(appCRS, dataSourceCRS);
  }

  /**
   * Transforms the geometries in the given (intersects) spatial filter using the specified transformation.
   *
   * @param filter the spatial filter, currently only intersects filters are supported
   * @param transform the transformation to apply
   * @return the transformed filter
   */
  public static Filter transformFilterGeometries(@NonNull Filter filter, @Nullable MathTransform transform) {
    if (transform != null) {
      // Add transform for Intersects filter only, others not supported
      FilterVisitor visitor = new DefaultFilterVisitor() {
        @Override
        public Object visit(Intersects filter, Object data) {
          MathTransform transform = (MathTransform) data;
          logger.trace("Transforming filter geometry with: {}", transform);
          String geomWKT = filter.getExpression2().toString();
          logger.trace("Input filter geometry: {}", geomWKT);
          try {
            Geometry geom = wktReader.read(geomWKT);
            geom = JTS.transform(geom, transform);
            logger.trace("Transformed filter geometry: {}", geom.toText());
            if (filter instanceof IntersectsImpl intersectsImpl) {
              intersectsImpl.setExpression2(new LiteralExpressionImpl(geom));
            } else {
              logger.warn(
                  "Cannot update Intersects filter of type {}, leaving geometry untransformed. Filtered results will be inaccurate.",
                  filter.getClass().getName());
            }
          } catch (ParseException | TransformException e) {
            logger.error(
                "Error transforming filter geometry: {}. Filtered results will be inaccurate.",
                geomWKT,
                e);
          }
          return data;
        }
      };
      filter.accept(visitor, transform);
    }
    return filter;
  }
}
