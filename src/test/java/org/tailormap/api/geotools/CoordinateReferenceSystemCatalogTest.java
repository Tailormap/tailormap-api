/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.geotools.api.referencing.FactoryException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CoordinateReferenceSystemCatalogTest {
  @ParameterizedTest
  @CsvSource({
    // WGS84 datum
    "EPSG:4326, true",
    "EPSG:3857, true",
    // TOWGS84 parameters
    "EPSG:28992, true",
    "EPSG:3447, true",
    // NAD27(76): neither
    "EPSG:4608, false",
    "EPSG:2017, false"
  })
  void should_determine_datum_shift(String code, boolean expected) throws FactoryException {
    assertEquals(expected, CoordinateReferenceSystemCatalog.hasDatumShift(TransformationUtil.decode(code)));
  }
}
