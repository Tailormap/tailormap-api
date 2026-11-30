/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.geotools.api.data.Query;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterFactory;
import org.geotools.api.filter.expression.Function;
import org.geotools.api.filter.sort.SortOrder;
import org.geotools.api.referencing.FactoryException;
import org.geotools.filter.text.cql2.CQLException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.geotools.FilterUtil;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.json.AppLayerSettings;
import org.tailormap.api.viewer.model.UniqueValuesResponse;

public class UniqueValuesHelper {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  /**
   * Get the unique values of an attribute.
   *
   * @param application the application for a viewer request, or {@code null} for admin usage
   * @param appLayerSettings the app layer settings for a viewer request, used to check the filter only uses
   *     attributes that are not hidden; ignored for admin usage
   */
  public static UniqueValuesResponse getUniqueValues(
      @Nullable Application application,
      @Nullable AppLayerSettings appLayerSettings,
      TMFeatureType tmft,
      String attributeName,
      String filter,
      FilterFactory ff,
      FeatureSourceFactoryHelper featureSourceFactoryHelper,
      Boolean useGeotoolsUniqueFunction) {
    final UniqueValuesResponse uniqueValuesResponse = new UniqueValuesResponse().filterApplied(false);
    SimpleFeatureSource fs = null;
    try {
      Filter existingFilter = null;
      fs = featureSourceFactoryHelper.openGeoToolsFeatureSource(tmft);
      if (null != filter) {
        existingFilter = parseFilter(filter, application, appLayerSettings, tmft, fs);
      }
      logger.trace("existingFilter: {}", existingFilter);

      Filter notNull = ff.not(ff.isNull(ff.property(attributeName)));
      Filter f = notNull;
      if (null != existingFilter) {
        f = ff.and(notNull, existingFilter);
        uniqueValuesResponse.filterApplied(true);
      }

      Query q = new Query(tmft.getName(), f);
      q.setPropertyNames(attributeName);

      // and then there are 2 scenarios:
      // there might be a performance benefit for one or the other
      if (!useGeotoolsUniqueFunction) {
        // Only sort here: the unique function result is sorted in a TreeSet below, and a WFS 2.0.0 that doesn't
        // implement sorting gives an error when sorting (see SortingWFS_2_0_Strategy)
        q.setSortBy(ff.sort(attributeName, SortOrder.ASCENDING));
        logger.trace("Unique values query: {}", q);
        // #1 use a feature visitor to get the unique values
        // not recommended, as it may not be performant
        logger.trace("Using feature visitor to get unique values");
        fs.getFeatures(q)
            .accepts(
                feature -> uniqueValuesResponse.addValuesItem(
                    feature.getProperty(attributeName).getValue()),
                null);
      } else {
        // #2 or use a Function to get the unique values
        // this is the recommended way, uses SQL "distinct"
        logger.trace("Using geotools unique collection function to get unique values");
        Function unique = ff.function("Collection_Unique", ff.property(attributeName));
        Object o = unique.evaluate(fs.getFeatures(q));
        if (o instanceof Set<?> uniqueValues) {
          uniqueValuesResponse.setValues(new TreeSet<>(uniqueValues));
        }
      }
    } catch (ResponseStatusException e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      // Report the error instead of returning an empty list of values
      logger.error(
          "Error getting unique values for attribute {} of feature type {}",
          attributeName,
          tmft.getName(),
          e);
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Error getting unique values for attribute \"%s\" of feature type \"%s\": %s"
              .formatted(
                  attributeName,
                  tmft.getName(),
                  e.getMessage() != null
                      ? e.getMessage()
                      : e.getClass().getName()),
          e);
    } finally {
      if (fs != null) {
        fs.getDataStore().dispose();
      }
    }

    return uniqueValuesResponse;
  }

  /**
   * Parse an ECQL filter from the request.
   *
   * @throws ResponseStatusException with status 400 if the filter is invalid
   */
  private static Filter parseFilter(
      String filter,
      @Nullable Application application,
      @Nullable AppLayerSettings appLayerSettings,
      TMFeatureType tmft,
      SimpleFeatureSource fs) {
    try {
      if (application == null) {
        // Admin usage does not have application context
        return FilterUtil.parseFilter(filter);
      } else {
        return FilterUtil.parseFilter(
            filter,
            application,
            fs,
            tmft,
            Objects.requireNonNull(appLayerSettings, "appLayerSettings is required for viewer requests"));
      }
    } catch (CQLException | FactoryException | UnsupportedOperationException e) {
      logger.error("Could not parse requested filter", e);
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Could not parse requested filter: " + e.getMessage(), e);
    }
  }
}
