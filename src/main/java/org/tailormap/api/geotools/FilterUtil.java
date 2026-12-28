/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import static org.tailormap.api.persistence.helper.TMFeatureTypeHelper.getNonHiddenAttributeNames;

import java.lang.invoke.MethodHandles;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.filter.Filter;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.filter.FilterAttributeExtractor;
import org.geotools.filter.text.cql2.CQLException;
import org.geotools.filter.text.ecql.ECQL;
import org.geotools.referencing.CRS;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.json.AppLayerSettings;

public class FilterUtil {
  private static final Pattern sridPattern = Pattern.compile("(?i)SRID=\\d+;");
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  private FilterUtil() {
    /* utility class */
  }

  /**
   * Parses an ECQL filter string into a GeoTools Filter without an application context, so without transforming
   * geometries. Does not check the attributes used in the filter, so only for admin usage or to validate a filter for
   * a layer without a feature type. Use {@link #parseFilter(String, Application, SimpleFeatureSource, TMFeatureType,
   * AppLayerSettings)} for viewer requests.
   *
   * @param filterECQL the ECQL filter string
   * @return the parsed filter
   * @throws CQLException if the filter cannot be parsed
   */
  @SuppressWarnings("PMD.UseFilterUtil")
  @NonNull public static Filter parseFilter(@NonNull String filterECQL) throws CQLException {
    return ECQL.toFilter(filterECQL);
  }

  /**
   * Parses an ECQL filter string from a viewer request into a GeoTools Filter without transforming geometries, for a
   * filter that is not used by Tailormap itself but passed on to a service which handles the CRS (such as the
   * CQL_FILTER of a proxied WMS request). The filter may only use attributes of the feature type that are not hidden
   * in the feature type or app layer settings, and the default geometry attribute.
   *
   * @param filterECQL the ECQL filter string
   * @param featureType the feature type of the app layer
   * @param appLayerSettings the app layer settings
   * @return the parsed filter
   * @throws CQLException if the filter cannot be parsed or uses an attribute that is hidden or does not exist
   */
  @NonNull public static Filter parseFilter(
      @NonNull String filterECQL, @NonNull TMFeatureType featureType, @NonNull AppLayerSettings appLayerSettings)
      throws CQLException {
    Filter filter = parseFilter(filterECQL);
    checkFilterAttributes(filter, featureType, appLayerSettings);
    return filter;
  }

  /**
   * Parses an ECQL filter string from a viewer request into a GeoTools Filter, transforming geometries to the data
   * source CRS if needed/possible. The filter may only use attributes of the feature type that are not hidden in the
   * feature type or app layer settings, and the default geometry attribute.
   *
   * @param filterECQL the ECQL filter string
   * @param application the application context
   * @param featureSource the feature source
   * @param featureType the feature type of the app layer
   * @param appLayerSettings the app layer settings
   * @return the parsed filter, with geometries transformed to the data source CRS if needed
   * @throws CQLException if the filter cannot be parsed or uses an attribute that is hidden or does not exist
   * @throws FactoryException if there is an error with the CRS
   * @throws UnsupportedOperationException if the filter SRID does not match the application CRS or different SRID
   *     appear in the filter
   */
  @NonNull public static Filter parseFilter(
      @NonNull String filterECQL,
      @NonNull Application application,
      @NonNull SimpleFeatureSource featureSource,
      @NonNull TMFeatureType featureType,
      @NonNull AppLayerSettings appLayerSettings)
      throws CQLException, FactoryException, UnsupportedOperationException {
    Filter filter = parseFilter(filterECQL, application, featureSource);
    checkFilterAttributes(filter, featureType, appLayerSettings);
    return filter;
  }

  /**
   * Check that a filter only uses attributes that are available in the viewer: attributes of the feature type that
   * are not hidden in the feature type settings or the app layer settings. The default geometry attribute is always
   * allowed, it is always returned for features. Attribute names must match exactly.
   *
   * @throws CQLException if the filter uses an attribute that is not available or a property name that can't be
   *     determined
   */
  private static void checkFilterAttributes(
      Filter filter, TMFeatureType featureType, AppLayerSettings appLayerSettings) throws CQLException {
    FilterAttributeExtractor extractor = new FilterAttributeExtractor();
    filter.accept(extractor, null);
    if (extractor.isUsingDynamincProperties()) {
      throw new CQLException("Filter uses an unavailable attribute: dynamic property names are not allowed");
    }
    Set<String> allowedAttributes = new HashSet<>(getNonHiddenAttributeNames(featureType, appLayerSettings));
    if (featureType.getDefaultGeometryAttribute() != null) {
      allowedAttributes.add(featureType.getDefaultGeometryAttribute());
    }
    for (String attributeName : extractor.getAttributeNameSet()) {
      if (!allowedAttributes.contains(attributeName)) {
        throw new CQLException("Filter uses an unavailable attribute: " + attributeName);
      }
    }
  }

  /**
   * Parses an ECQL filter string into a GeoTools Filter, transforming geometries to the data source CRS if
   * needed/possible. Does not check the attributes used in the filter, so only for admin usage. Use
   * {@link #parseFilter(String, Application, SimpleFeatureSource, TMFeatureType, AppLayerSettings)} for viewer
   * requests.
   *
   * @param filterECQL the ECQL filter string
   * @param application the application context
   * @param featureSource the feature source
   * @return the parsed filter, with geometries transformed to the data source CRS if needed
   * @throws CQLException if the filter cannot be parsed
   * @throws FactoryException if there is an error with the CRS
   * @throws UnsupportedOperationException if the filter SRID does not match the application CRS or different SRID
   *     appear in the filter
   */
  @NonNull public static Filter parseFilter(
      @NonNull String filterECQL, @NonNull Application application, @NonNull SimpleFeatureSource featureSource)
      throws CQLException, FactoryException, UnsupportedOperationException {
    @SuppressWarnings("PMD.UseFilterUtil")
    Filter filter = ECQL.toFilter(filterECQL);
    // if the filter is spatial/has EWKT geometries and the SRID is different from the data source
    // we need to transform the geometries to the data source CRS
    String foundSrid = null;
    final Matcher sridMatcher = sridPattern.matcher(filterECQL);
    while (sridMatcher.find()) {
      // only support the EPSG authority for now, so we replace the SRID= with EPSG: and remove the trailing ;
      String srid = sridMatcher
          .group()
          .replaceAll("(?i)SRID=", CoordinateReferenceSystemCatalog.EPSG_PREFIX)
          .replace(";", "");
      if (foundSrid == null) {
        foundSrid = srid;
      } else if (!foundSrid.equalsIgnoreCase(srid)) {
        throw new UnsupportedOperationException("All SRIDs in filter must be identical");
      }
    }
    if (foundSrid != null) {
      logger.trace("Filter contains SRID, checking if transformation is needed");
      CoordinateReferenceSystem dataSourceCRS = featureSource.getSchema().getCoordinateReferenceSystem();
      CoordinateReferenceSystem filterCRS = TransformationUtil.decodeLongitudeFirst(foundSrid);
      CoordinateReferenceSystem appCRS = TransformationUtil.decodeLongitudeFirst(application.getCrs());

      if (!CRS.isEquivalent(appCRS, filterCRS)) {
        // only support application CRS input
        throw new UnsupportedOperationException("Filter SRID does not match application CRS");
      }

      if (!CRS.isEquivalent(dataSourceCRS, filterCRS)) {
        MathTransform transform = TransformationUtil.getTransformationToDataSource(application, featureSource);
        if (transform != null) {
          filter = TransformationUtil.transformFilterGeometries(filter, transform);
        }
      }
    }
    return filter;
  }
}
