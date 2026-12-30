/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.prometheus;

/** Defines tag names used in Micrometer / Prometheus metrics for the Tailormap API. */
public final class TagNames {
  private TagNames() {
    // constants class
  }

  // Metric names
  public static final String METRICS_APP_REQUEST_COUNTER_NAME = "tailormap_app_request";

  // Tags for the counters
  public static final String METRICS_APP_NAME_TAG = "appName";
  public static final String METRICS_APP_TYPE_TAG = "appType";
  public static final String METRICS_APP_ID_TAG = "appId";
  public static final String METRICS_APP_LAYER_ID_TAG = "appLayerId";
  public static final String METRICS_APP_LAYER_NAME_TAG = "appLayerName";
  public static final String METRICS_APP_LAYER_TITLE_TAG = "appLayerTitle";

  public static final String APP_ID_REPLACE_TOKEN = "#APP_ID#";
  public static final String NUMBER_OF_DAYS_REPLACE_TOKEN = "#NUMBER_OF_DAYS#";
}
