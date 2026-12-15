/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import org.geotools.api.feature.type.AttributeType;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.ows.wms.CRSEnvelope;
import org.geotools.referencing.CRS;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.tailormap.api.persistence.json.Bounds;
import org.tailormap.api.persistence.json.TMAttributeType;

public class GeoToolsHelper {

  public static Bounds boundsFromCRSEnvelope(CRSEnvelope crsEnvelope) {
    return crsEnvelope == null
        ? null
        : new Bounds()
            .maxx(crsEnvelope.getMaxX())
            .maxy(crsEnvelope.getMaxY())
            .minx(crsEnvelope.getMinX())
            .miny(crsEnvelope.getMinY());
  }

  public static Bounds fromCRS(CoordinateReferenceSystem crs) {
    final org.geotools.api.geometry.Bounds crsEnvelope = CRS.getEnvelope(crs);
    final CRS.AxisOrder axisOrder = CRS.getAxisOrder(crs);

    return crsEnvelope == null
        ? null
        : switch (axisOrder) {
          case EAST_NORTH, INAPPLICABLE ->
            // eg. EPSG:3857, EPSG:28992
            new Bounds()
                .maxx(crsEnvelope.getUpperCorner().getOrdinate(0))
                .maxy(crsEnvelope.getUpperCorner().getOrdinate(1))
                .minx(crsEnvelope.getLowerCorner().getOrdinate(0))
                .miny(crsEnvelope.getLowerCorner().getOrdinate(1));
          case NORTH_EAST ->
            // eg. EPSG:3034, EPSG:4326
            // EPSG:3034 (ETRS89-extended / LCC Europe) with an authoritative axis order of [Northing,
            // Easting] (or [Y, X])
            new Bounds()
                .maxx(crsEnvelope.getUpperCorner().getOrdinate(1))
                .maxy(crsEnvelope.getUpperCorner().getOrdinate(0))
                .minx(crsEnvelope.getLowerCorner().getOrdinate(1))
                .miny(crsEnvelope.getLowerCorner().getOrdinate(0));
        };
  }

  public static Bounds fromEnvelope(Envelope envelope) {
    return envelope == null
        ? null
        : new Bounds()
            .maxx(envelope.getMaxX())
            .maxy(envelope.getMaxY())
            .minx(envelope.getMinX())
            .miny(envelope.getMinY());
  }

  public static String crsToString(CoordinateReferenceSystem crs) {
    return crs == null ? null : CRS.toSRS(crs);
  }

  public static TMAttributeType toAttributeType(AttributeType gtType) {
    Class<?> binding = gtType.getBinding();
    if (binding.equals(MultiPolygon.class)) {
      return TMAttributeType.MULTIPOLYGON;
    }
    if (binding.equals(Polygon.class)) {
      return TMAttributeType.POLYGON;
    }
    if (binding.equals(MultiLineString.class)) {
      return TMAttributeType.MULTILINESTRING;
    }
    if (binding.equals(LineString.class)) {
      return TMAttributeType.LINESTRING;
    }
    if (binding.equals(MultiPoint.class)) {
      return TMAttributeType.MULTIPOINT;
    }
    if (binding.equals(Point.class)) {
      return TMAttributeType.POINT;
    }
    if (binding.equals(Geometry.class)) {
      return TMAttributeType.GEOMETRY;
    }
    if (binding.equals(GeometryCollection.class)) {
      return TMAttributeType.GEOMETRY_COLLECTION;
    }
    if (binding.equals(Boolean.class)) {
      return TMAttributeType.BOOLEAN;
    }
    if (binding.equals(Long.class) || binding.equals(Integer.class) || binding.equals(Short.class)) {
      return TMAttributeType.INTEGER;
    }
    if (binding.equals(Double.class) || binding.equals(Float.class) || binding.equals(BigDecimal.class)) {
      return TMAttributeType.DOUBLE;
    }
    if (binding.equals(String.class)) {
      return TMAttributeType.STRING;
    }
    if (binding.equals(Timestamp.class)) {
      return TMAttributeType.TIMESTAMP;
    }
    if (binding.equals(Date.class)) {
      return TMAttributeType.DATE;
    }
    return TMAttributeType.OBJECT;
  }
}
