/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TransformationUtilTest {

  @ParameterizedTest
  @CsvSource({"EPSG:28992, 28992", "EPSG:4326, 4326", "3857, 3857"})
  void should_return_srid_for_crs_code(String code, int expected) {
    assertEquals(expected, TransformationUtil.toSrid(code));
  }

  @Test
  void should_return_null_when_code_has_no_number() {
    assertNull(TransformationUtil.toSrid("EPSG:abc"));
  }

  @ParameterizedTest
  @CsvSource({
    "EPSG:28992, EPSG:28992, true",
    "epsg:28992, EPSG:28992, true",
    "CRS:84, EPSG:4326, true",
    "EPSG:3857, EPSG:28992, false",
    "EPSG:4258, EPSG:4326, false",
    "EPSG:25832, EPSG:32632, false",
    "Amersfoort / RD New, EPSG:28992, false"
  })
  void should_compare_decoded_crses(String crsCode1, String crsCode2, boolean expected) {
    assertEquals(expected, TransformationUtil.isSameCrs(crsCode1, crsCode2));
    assertEquals(expected, TransformationUtil.isSameCrs(crsCode2, crsCode1));
  }

  @Test
  void should_not_be_same_crs_when_code_is_null() {
    assertFalse(TransformationUtil.isSameCrs(null, "EPSG:28992"));
    assertFalse(TransformationUtil.isSameCrs("EPSG:28992", null));
  }
}
