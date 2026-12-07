/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import java.lang.invoke.MethodHandles;
import java.time.Duration;
import java.util.List;
import org.geotools.api.geometry.Bounds;
import org.geotools.api.metadata.extent.GeographicBoundingBox;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.datum.Datum;
import org.geotools.api.referencing.datum.GeodeticDatum;
import org.geotools.referencing.CRS;
import org.geotools.referencing.datum.DefaultGeodeticDatum;
import org.geotools.referencing.util.CRSUtilities;
import org.geotools.referencing.wkt.Formattable;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.admin.model.CrsDetails;
import org.tailormap.api.admin.model.CrsInfo;
import org.tailormap.api.admin.model.CrsPage;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.CatalogUnavailableException;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.CrsType;
import org.tailormap.api.geotools.CoordinateReferenceSystemCatalog.Entry;
import org.tailormap.api.viewer.model.ErrorResponse;

/** Admin controller to search the coordinate reference systems (CRSes) known to GeoTools. */
@RestController
public class CoordinateReferenceSystemAdminController {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  /** How long a request waits for the catalogue to be built after startup before returning 503. */
  private static final Duration CATALOG_WAIT_TIMEOUT = Duration.ofSeconds(30);

  private static final int MAX_PAGE_SIZE = 1000;

  private final CoordinateReferenceSystemCatalog catalog;

  public CoordinateReferenceSystemAdminController(CoordinateReferenceSystemCatalog catalog) {
    this.catalog = catalog;
  }

  @ExceptionHandler({ResponseStatusException.class})
  public ResponseEntity<?> handleException(ResponseStatusException ex) {
    // wrap the exception in a proper json response
    return ResponseEntity.status(ex.getStatusCode())
        .headers(ex.getHeaders())
        .contentType(MediaType.APPLICATION_JSON)
        .body(new ErrorResponse()
            .message(
                ex.getReason() != null
                    ? ex.getReason()
                    : ex.getBody().getTitle())
            .code(ex.getStatusCode().value()));
  }

  @Operation(
      summary = "Search coordinate reference systems",
      description = "Search the two-dimensional projected and geographic CRSes from the GeoTools EPSG database")
  @GetMapping(path = "${tailormap-api.admin.base-path}/crs", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<CrsPage> list(
      @Parameter(description = "Case-insensitive text to match with the code or name")
          @RequestParam(required = false)
          String filter,
      @Parameter(description = "CRS type: projected or geographic") @RequestParam(required = false) String type,
      @Parameter(description = "Zero-based page number") @RequestParam(defaultValue = "0") int page,
      @Parameter(description = "Page size, at most " + MAX_PAGE_SIZE) @RequestParam(defaultValue = "50")
          int size) {
    if (page < 0) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page must be zero or greater");
    }
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "size must be between 1 and " + MAX_PAGE_SIZE);
    }
    CrsType crsType = null;
    if (type != null && !type.isBlank()) {
      crsType = CrsType.fromValue(type)
          .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid type: " + type));
    }

    List<Entry> matches;
    try {
      matches = catalog.find(filter, crsType, CATALOG_WAIT_TIMEOUT);
    } catch (CatalogUnavailableException e) {
      throw unavailable(e);
    }

    long from = Math.min((long) page * size, matches.size());
    int to = (int) Math.min(from + size, matches.size());
    List<CrsInfo> items =
        matches.subList((int) from, to).stream().map(this::toCrsInfo).toList();

    return ResponseEntity.ok(
        new CrsPage().total(matches.size()).page(page).size(size).items(items));
  }

  @Operation(
      summary = "Get coordinate reference system details",
      description = "Get the details of a CRS from the catalogue, including its WKT definition and bounds")
  @GetMapping(path = "${tailormap-api.admin.base-path}/crs/{code}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<CrsDetails> get(
      @Parameter(description = "CRS code, for example EPSG:3447") @PathVariable String code) {
    Entry entry;
    try {
      entry = catalog.get(code, CATALOG_WAIT_TIMEOUT)
          .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown CRS: " + code));
    } catch (CatalogUnavailableException e) {
      throw unavailable(e);
    }

    CoordinateReferenceSystem crs;
    try {
      // Same axis order as the CRS of an application, see Application.getGeoToolsCoordinateReferenceSystem()
      crs = CRS.decode(entry.code());
    } catch (FactoryException e) {
      logger.error("Error decoding CRS {}", entry.code(), e);
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Error decoding CRS");
    }
    if (!(crs instanceof Formattable formattable)) {
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "CRS can not be formatted as WKT");
    }

    return ResponseEntity.ok(new CrsDetails()
        .code(entry.code())
        .name(entry.name())
        .type(CrsDetails.TypeEnum.fromValue(entry.type().getValue()))
        .unit(entry.unit())
        .areaOfUse(entry.areaOfUse())
        .bounds(getBounds(crs))
        .wgs84Bounds(getWgs84Bounds(crs))
        // lenient, because strict WKT1 can not be formatted for some CRSes, such as polar ones (EPSG:3031)
        .definition(formattable.toWKT(0, false))
        .hasDatumShift(hasDatumShift(crs)));
  }

  private CrsInfo toCrsInfo(Entry entry) {
    return new CrsInfo()
        .code(entry.code())
        .name(entry.name())
        .type(CrsInfo.TypeEnum.fromValue(entry.type().getValue()))
        .unit(entry.unit())
        .areaOfUse(entry.areaOfUse());
  }

  private static ResponseStatusException unavailable(CatalogUnavailableException e) {
    logger.warn("{}", e.getMessage());
    ResponseStatusException ex = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    ex.getHeaders().set(HttpHeaders.RETRY_AFTER, "10");
    return ex;
  }

  /** Bounds of the area of use in CRS units, with x as easting/longitude regardless of the axis order of the CRS. */
  private static org.tailormap.api.persistence.json.@Nullable Bounds getBounds(CoordinateReferenceSystem crs) {
    Bounds envelope = CRS.getEnvelope(crs);
    if (envelope == null) {
      return null;
    }
    int x = 0;
    int y = 1;
    if (CRS.getAxisOrder(crs) == CRS.AxisOrder.NORTH_EAST) {
      x = 1;
      y = 0;
    }
    return new org.tailormap.api.persistence.json.Bounds()
        .minx(envelope.getMinimum(x))
        .miny(envelope.getMinimum(y))
        .maxx(envelope.getMaximum(x))
        .maxy(envelope.getMaximum(y));
  }

  private static org.tailormap.api.persistence.json.@Nullable Bounds getWgs84Bounds(CoordinateReferenceSystem crs) {
    GeographicBoundingBox bbox = CRS.getGeographicBoundingBox(crs);
    if (bbox == null) {
      return null;
    }
    return new org.tailormap.api.persistence.json.Bounds()
        .minx(bbox.getWestBoundLongitude())
        .miny(bbox.getSouthBoundLatitude())
        .maxx(bbox.getEastBoundLongitude())
        .maxy(bbox.getNorthBoundLatitude());
  }

  /**
   * Whether the datum of the CRS can be transformed to WGS84 without a grid: the datum is WGS84 or has Bursa-Wolf
   * (TOWGS84) parameters.
   */
  private static boolean hasDatumShift(CoordinateReferenceSystem crs) {
    Datum datum = CRSUtilities.getDatum(crs);
    if (!(datum instanceof GeodeticDatum geodeticDatum)) {
      return false;
    }
    if (CRS.equalsIgnoreMetadata(geodeticDatum, DefaultGeodeticDatum.WGS84)) {
      return true;
    }
    return geodeticDatum instanceof DefaultGeodeticDatum defaultDatum
        && defaultDatum.getBursaWolfParameters().length > 0;
  }
}
