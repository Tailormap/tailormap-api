/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import org.geotools.api.filter.FilterFactory;
import org.geotools.factory.CommonFactoryFinder;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.json.AppLayerSettings;

class UniqueValuesHelperTest {
  private final FilterFactory ff = CommonFactoryFinder.getFilterFactory();

  /**
   * An error reading the values should be reported, not result in an empty list of values. A filter with an unknown
   * attribute is rejected before reading values, so this is a unit test with an error opening the feature source.
   */
  @Test
  @SuppressWarnings("PMD.DisposeDataStore") // openGeoToolsFeatureSource() throws, nothing to dispose
  void error_getting_unique_values_should_be_reported() throws IOException {
    FeatureSourceFactoryHelper helper = mock(FeatureSourceFactoryHelper.class);
    when(helper.openGeoToolsFeatureSource(any(TMFeatureType.class)))
        .thenThrow(new IOException("Connection refused"));
    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> UniqueValuesHelper.getUniqueValues(
            new Application(),
            new AppLayerSettings(),
            new TMFeatureType().setName("test"),
            "naam",
            null,
            ff,
            helper,
            true));
    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, e.getStatusCode());
    assertThat(
        e.getReason(),
        startsWith("Error getting unique values for attribute \"naam\" of feature type \"test\""));
  }
}
