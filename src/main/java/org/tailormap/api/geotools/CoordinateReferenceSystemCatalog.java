/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import java.lang.invoke.MethodHandles;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.geotools.api.metadata.extent.Extent;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CRSAuthorityFactory;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.crs.GeographicCRS;
import org.geotools.api.referencing.crs.ProjectedCRS;
import org.geotools.api.referencing.datum.Datum;
import org.geotools.api.referencing.datum.GeodeticDatum;
import org.geotools.referencing.CRS;
import org.geotools.referencing.datum.DefaultGeodeticDatum;
import org.geotools.referencing.util.CRSUtilities;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.admin.model.CrsInfo;
import org.tailormap.api.persistence.json.Bounds;

/**
 * In-memory catalogue of the two-dimensional projected and geographic coordinate reference systems from the GeoTools
 * EPSG database. Building the catalogue means decoding every CRS (several seconds), so it is built once in a background
 * thread when the application is ready, or on the first request if that comes earlier.
 */
@Service
public class CoordinateReferenceSystemCatalog {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  public static final String EPSG_PREFIX = "EPSG:";

  /** CRS type, as used in the admin API. */
  public enum CrsType {
    PROJECTED("projected"),
    GEOGRAPHIC("geographic");

    private final String value;

    CrsType(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }

    public static Optional<CrsType> fromValue(String value) {
      for (CrsType t : values()) {
        if (t.value.equalsIgnoreCase(value)) {
          return Optional.of(t);
        }
      }
      return Optional.empty();
    }
  }

  /**
   * A catalogue entry.
   *
   * @param code the code, for example {@code EPSG:3447}
   * @param name the name, for example {@code ETRS89 / Belgian Lambert 2005}
   * @param type projected or geographic
   * @param unit the unit if all axes use the same unit, otherwise {@code null}
   * @param areaOfUse description of the area of use, may be {@code null}
   * @param bounds area of use in CRS units, may be {@code null}
   * @param hasDatumShift whether the CRS can be transformed to WGS84 without a grid
   */
  public record Entry(
      String code,
      String name,
      CrsType type,
      @Nullable String unit,
      @Nullable String areaOfUse,
      @Nullable Bounds bounds,
      boolean hasDatumShift) {
    public CrsInfo toCrsInfo() {
      return new CrsInfo()
          .code(code)
          .name(name)
          .type(CrsInfo.TypeEnum.fromValue(type.getValue()))
          .unit(unit)
          .areaOfUse(areaOfUse)
          .bounds(bounds)
          .hasDatumShift(hasDatumShift);
    }

    private boolean matches(String lowerCaseFilter) {
      return code.toLowerCase(Locale.ROOT).contains(lowerCaseFilter)
          || name.toLowerCase(Locale.ROOT).contains(lowerCaseFilter);
    }
  }

  /** Thrown when the catalogue is not available (yet). */
  public static class CatalogUnavailableException extends Exception {
    public CatalogUnavailableException(String message, @Nullable Throwable cause) {
      super(message, cause);
    }

    /** Returns a 503 response that asks the client to retry, for when a request needs the catalogue. */
    public ResponseStatusException toResponseStatusException() {
      logger.warn("{}", getMessage());
      ResponseStatusException ex = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, getMessage());
      ex.getHeaders().set(HttpHeaders.RETRY_AFTER, "10");
      return ex;
    }
  }

  /**
   * Holds the future catalogue, keyed on normalised code in code order. Reset to {@code null} when building fails.
   */
  private final AtomicReference<@Nullable CompletableFuture<Map<String, Entry>>> catalog = new AtomicReference<>();

  @EventListener(ApplicationReadyEvent.class)
  @SuppressWarnings("FutureReturnValueIgnored") // errors are logged by the builder thread
  public void onApplicationReady() {
    getOrStartBuilding();
  }

  /** Get the future catalogue, starting a background thread to build it when there is none yet. */
  private CompletableFuture<Map<String, Entry>> getOrStartBuilding() {
    while (true) {
      CompletableFuture<Map<String, Entry>> existing = catalog.get();
      if (existing != null) {
        return existing;
      }
      CompletableFuture<Map<String, Entry>> future = new CompletableFuture<>();
      if (catalog.compareAndSet(null, future)) {
        Thread.ofPlatform().daemon().name("crs-catalog-builder").start(() -> build(future));
        return future;
      }
    }
  }

  private void build(CompletableFuture<Map<String, Entry>> future) {
    try {
      future.complete(buildCatalog());
    } catch (Throwable e) {
      logger.error("Error building coordinate reference system catalogue", e);
      // allow a retry on the next request
      catalog.compareAndSet(future, null);
      future.completeExceptionally(e);
    }
  }

  private static Map<String, Entry> buildCatalog() throws FactoryException {
    long start = System.nanoTime();
    logger.info("Start building coordinate reference system catalogue");
    CRSAuthorityFactory factory = CRS.getAuthorityFactory(true);
    Set<String> codes = factory.getAuthorityCodes(CoordinateReferenceSystem.class);

    List<Entry> entries = new ArrayList<>();
    int skipped = 0;
    for (String code : codes) {
      // Leave out other authorities (AUTO, CRS)
      if (!code.startsWith(EPSG_PREFIX) || TransformationUtil.toSrid(code) == null) {
        continue;
      }
      try {
        String name = factory.getDescriptionText(code).toString(Locale.ROOT);
        CoordinateReferenceSystem crs = factory.createCoordinateReferenceSystem(code);
        // Leave out aliases such as EPSG:900913 from GeoToolsEPSGAliasesConfiguration: their definition has the
        // identifier of the CRS they are an alias for (EPSG:3857)
        if (!hasIdentifier(crs, code)) {
          continue;
        }
        CrsType type = getType(crs);
        if (type == null || crs.getCoordinateSystem().getDimension() != 2) {
          continue;
        }
        entries.add(new Entry(
            code, name, type, getUnit(crs), getAreaOfUse(crs), getBounds(crs), hasDatumShift(crs)));
      } catch (Exception e) {
        // Some CRSes use projections that GeoTools does not support, those can not be used anyway
        logger.trace("Skipping CRS {}: {}", code, e.getMessage());
        skipped++;
      }
    }
    entries.sort(Comparator.comparingInt(e -> Objects.requireNonNull(TransformationUtil.toSrid(e.code()))));

    Map<String, Entry> result = new LinkedHashMap<>();
    entries.forEach(e -> result.put(e.code(), e));
    logger.info(
        "Built coordinate reference system catalogue with {} entries ({} skipped) in {} ms",
        result.size(),
        skipped,
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    return Collections.unmodifiableMap(result);
  }

  /**
   * Find catalogue entries matching a filter.
   *
   * @param filter case-insensitive text to match with the code or name, may be {@code null} or blank to match all
   * @param type the type to match, {@code null} to match all
   * @param timeout how long to wait for the catalogue to be built
   * @return matching entries in code order
   * @throws CatalogUnavailableException if the catalogue is not built within the timeout or building failed
   */
  public List<Entry> find(@Nullable String filter, @Nullable CrsType type, Duration timeout)
      throws CatalogUnavailableException {
    String lowerCaseFilter = filter == null ? "" : filter.trim().toLowerCase(Locale.ROOT);
    return getCatalog(timeout).values().stream()
        .filter(e -> type == null || e.type() == type)
        .filter(e -> lowerCaseFilter.isEmpty() || e.matches(lowerCaseFilter))
        .toList();
  }

  /**
   * Get a catalogue entry.
   *
   * @param code the code, for example {@code EPSG:3447} (case-insensitive)
   * @param timeout how long to wait for the catalogue to be built
   * @return the entry, or empty if the code is not in the catalogue
   * @throws CatalogUnavailableException if the catalogue is not built within the timeout or building failed
   */
  public Optional<Entry> get(String code, Duration timeout) throws CatalogUnavailableException {
    return Optional.ofNullable(getCatalog(timeout).get(code.trim().toUpperCase(Locale.ROOT)));
  }

  private Map<String, Entry> getCatalog(Duration timeout) throws CatalogUnavailableException {
    CompletableFuture<Map<String, Entry>> future = getOrStartBuilding();
    try {
      return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      throw new CatalogUnavailableException("The coordinate reference system catalogue is still being built", e);
    } catch (ExecutionException e) {
      throw new CatalogUnavailableException(
          "Error building the coordinate reference system catalogue", e.getCause());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CatalogUnavailableException(
          "Interrupted waiting for the coordinate reference system catalogue", e);
    }
  }

  public static @Nullable CrsType getType(CoordinateReferenceSystem crs) {
    if (crs instanceof ProjectedCRS) {
      return CrsType.PROJECTED;
    }
    if (crs instanceof GeographicCRS) {
      return CrsType.GEOGRAPHIC;
    }
    return null;
  }

  public static @Nullable String getUnit(CoordinateReferenceSystem crs) {
    return Optional.ofNullable(CRSUtilities.getUnit(crs.getCoordinateSystem()))
        .map(Objects::toString)
        .orElse(null);
  }

  public static @Nullable String getAreaOfUse(CoordinateReferenceSystem crs) {
    Extent extent = crs.getDomainOfValidity();
    if (extent == null || extent.getDescription() == null) {
      return null;
    }
    return extent.getDescription().toString(Locale.ROOT);
  }

  /** Bounds of the area of use in CRS units, with x as easting/longitude regardless of the axis order of the CRS. */
  public static @Nullable Bounds getBounds(CoordinateReferenceSystem crs) {
    org.geotools.api.geometry.Bounds envelope = CRS.getEnvelope(crs);
    if (envelope == null) {
      return null;
    }
    int x = 0;
    int y = 1;
    if (CRS.getAxisOrder(crs) == CRS.AxisOrder.NORTH_EAST) {
      x = 1;
      y = 0;
    }
    return new Bounds()
        .minx(envelope.getMinimum(x))
        .miny(envelope.getMinimum(y))
        .maxx(envelope.getMaximum(x))
        .maxy(envelope.getMaximum(y));
  }

  /**
   * Whether the datum of the CRS can be transformed to WGS84 without a grid: the datum is WGS84 or has Bursa-Wolf
   * (TOWGS84) parameters.
   */
  public static boolean hasDatumShift(CoordinateReferenceSystem crs) {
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

  private static boolean hasIdentifier(CoordinateReferenceSystem crs, String code) {
    return crs.getIdentifiers().stream()
        .anyMatch(id -> code.equalsIgnoreCase(id.getCodeSpace() + ":" + id.getCode()));
  }
}
