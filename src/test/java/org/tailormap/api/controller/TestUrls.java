/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.controller;

public final class TestUrls {
  private TestUrls() {
    // constants class
  }

  public static final String layerProvinciesWfs =
      "/app/default/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied";
  public static final String layerBegroeidTerreindeelPostgis =
      "/app/default/layer/lyr:snapshot-geoserver:postgis:begroeidterreindeel";
  public static final String layerBakPostgis = "/app/default/layer/lyr:snapshot-geoserver:postgis:bak";
  public static final String layerWaterdeelOracle = "/app/default/layer/lyr:snapshot-geoserver:oracle:WATERDEEL";
  public static final String layerWegdeelSqlServer = "/app/default/layer/lyr:snapshot-geoserver:sqlserver:wegdeel";
  public static final String layerOsmPolygonPostgis = "/app/default/layer/lyr:snapshot-geoserver:postgis:osm_polygon";
  public static final String layerOsmPolygonPostgisEuropeApp =
      "/app/europe/layer/lyr:snapshot-geoserver:postgis:osm_polygon";
  public static final String layerProxiedWithAuthInPublicApp =
      "/app/default/layer/lyr:bestuurlijkegebieden-proxied:Provinciegebied";
  public static final String layerBegroeidTerreindeelWfs11 =
      "/app/default/layer/lyr:geoserver-wfs11:postgis:begroeidterreindeel";
  public static final String layerBegroeidTerreindeelWfs20 =
      "/app/default/layer/lyr:geoserver-wfs20:postgis:begroeidterreindeel";
  public static final String layerGemeentegebiedWfs =
      "/app/default/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied";
  public static final String layerNwbWegvakkenWfs = "/app/default/layer/lyr:pdok-rws-nwbwegen:wegvakken";
  public static final String layerGemeentegebiedWfs11 =
      "/app/default/layer/lyr:pdok-bestuurlijkegebieden-wfs11:Gemeentegebied";
  public static final String layerKastSecuredWfs20 = "/app/secured/layer/lyr:geoserver-secured:secured:kast";
  public static final String layerKadastraalPerceel =
      "/app/default/layer/lyr:snapshot-geoserver:postgis:kadastraal_perceel";
}
