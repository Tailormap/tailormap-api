/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
