/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AttachmentsControllerTest {

  @ParameterizedTest
  @CsvSource({
    // consistent: extension matches the declared type
    "photo.png, image/png",
    "photo.PNG, image/png",
    "photo.jpg, image/jpeg",
    "drawing.svg, image/svg+xml",
    // consistent aliases that differ only in their top-level type (HTM-2438 false positive)
    "report.xml, text/xml",
    "report.xml, application/xml",
    // unknown or missing extension: cannot prove a mismatch, serving is sandboxed regardless
    "noextension, text/html",
    "archive.unknownext, application/octet-stream",
  })
  void accepts_consistent_or_underivable_types(String fileName, String mimeType) {
    assertTrue(AttachmentsController.mimeTypeMatchesFileExtension(fileName, mimeType));
  }

  @ParameterizedTest
  @CsvSource({
    // active content hiding behind an innocuous image extension
    "evil.png, text/html",
    "evil.jpg, image/svg+xml",
    // a mislabeled SVG claiming to be a raster image
    "evil.svg, image/png",
    // an unparseable MIME type for a known extension
    "photo.png, not-a-mime-type",
  })
  void rejects_mismatched_types(String fileName, String mimeType) {
    assertFalse(AttachmentsController.mimeTypeMatchesFileExtension(fileName, mimeType));
  }
}
