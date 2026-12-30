/*
 * Copyright (C) 2021 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.util;

public final class Constants {
  private Constants() {
    // constants class
  }

  public static final String ID = "id";
  public static final String NAME_REGEX = "^[a-zA-Z0-9-_]+";
  public static final String NAME_REGEX_INVALID_MESSAGE =
      "name must consist of alphanumeric characters, underscore or -";
  public static final String SEARCH_ID_FIELD = ID;
  public static final String SEARCH_LAYER = "searchLayer";
  public static final String INDEX_SEARCH_FIELD = "searchFields";
  public static final String INDEX_DISPLAY_FIELD = "displayFields";
  /** WGS 84 geometry, only for spatial filters. */
  public static final String INDEX_GEOM_FIELD = "geometry";
  /** Geometry in the CRS of the feature type, only to return in search results. */
  public static final String INDEX_SOURCE_GEOM_FIELD = "sourceGeometry";
  /** Feature id, the document id also has the id of the search index. */
  public static final String INDEX_FID_FIELD = "fid";

  public static final String UUID_REGEX = "(?i)^[\\da-f]{8}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{12}$";
}
