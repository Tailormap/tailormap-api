/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import java.lang.invoke.MethodHandles;
import java.time.Duration;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.NoSuchAuthorityCodeException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.referencing.wkt.Formattable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.annotation.AppRestController;
import org.tailormap.api.geotools.TransformationUtil;
import org.tailormap.api.viewer.model.ConfigResponse;

/**
 * Provides the WKT definition of a projection (coordinate reference system) as provided by GeoTools, independent of any
 * application, layer or user.
 */
@AppRestController
public class ProjectionController {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  private static final CacheControl CACHE_CONTROL =
      CacheControl.maxAge(Duration.ofDays(1)).cachePublic();

  @GetMapping(path = "${tailormap-api.base-path}/projection/{code}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ConfigResponse> getProjectionWKT(@PathVariable String code) {
    CoordinateReferenceSystem crs;
    try {
      crs = TransformationUtil.decode(code);
    } catch (NoSuchAuthorityCodeException e) {
      logger.debug("Unknown projection requested: {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown projection");
    } catch (FactoryException e) {
      logger.error("Error decoding projection", e);
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Error decoding projection");
    }

    if (!(crs instanceof Formattable formattable)) {
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR, "Projection can not be formatted as WKT");
    }
    ConfigResponse response = new ConfigResponse().key(code).value(formattable.toWKT(0, false));

    return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(response);
  }
}
