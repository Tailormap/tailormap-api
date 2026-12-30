/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.solr;

import static org.tailormap.api.util.Constants.INDEX_DISPLAY_FIELD;
import static org.tailormap.api.util.Constants.INDEX_FID_FIELD;
import static org.tailormap.api.util.Constants.INDEX_GEOM_FIELD;
import static org.tailormap.api.util.Constants.INDEX_SEARCH_FIELD;
import static org.tailormap.api.util.Constants.INDEX_SOURCE_GEOM_FIELD;
import static org.tailormap.api.util.Constants.SEARCH_ID_FIELD;
import static org.tailormap.api.util.Constants.SEARCH_LAYER;

import org.apache.solr.client.solrj.beans.Field;

public class FeatureIndexingDocument {
  /** Unique for each search index, because a feature type can have more than one. */
  @Field(value = SEARCH_ID_FIELD)
  @SuppressWarnings("unused")
  private final String id;

  @Field(value = INDEX_FID_FIELD)
  @SuppressWarnings("unused")
  private final String fid;

  @Field(value = SEARCH_LAYER)
  @SuppressWarnings("unused")
  private final Long searchLayer;

  @Field(value = INDEX_SEARCH_FIELD)
  @SuppressWarnings("unused")
  private String[] searchFields;

  @Field(value = INDEX_DISPLAY_FIELD)
  @SuppressWarnings("unused")
  private String[] displayFields;

  @Field(value = INDEX_GEOM_FIELD)
  private String geometry;

  @Field(value = INDEX_SOURCE_GEOM_FIELD)
  private String sourceGeometry;

  public FeatureIndexingDocument(String fid, Long searchLayerId) {
    this.id = searchLayerId + "/" + fid;
    this.fid = fid;
    this.searchLayer = searchLayerId;
  }

  /** Set the WGS 84 geometry (WKT), longitude first. */
  public void setGeometry(String wktGeometry) {
    this.geometry = wktGeometry;
  }

  public String getGeometry() {
    return geometry;
  }

  /** Set the geometry (WKT) in the CRS of the feature type. */
  public void setSourceGeometry(String wktGeometry) {
    this.sourceGeometry = wktGeometry;
  }

  public String getSourceGeometry() {
    return sourceGeometry;
  }

  public void setSearchFields(String[] searchFields) {
    this.searchFields = searchFields;
  }

  public void setDisplayFields(String[] displayFields) {
    this.displayFields = displayFields;
  }
}
