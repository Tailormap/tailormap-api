/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.controller;

public interface TestUrls {
  String layerProvinciesWfs = "/app/default/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied";
  String layerBegroeidTerreindeelPostgis = "/app/default/layer/lyr:snapshot-geoserver:postgis:begroeidterreindeel";
  String layerBakPostgis = "/app/default/layer/lyr:snapshot-geoserver:postgis:bak";
  String layerWaterdeelOracle = "/app/default/layer/lyr:snapshot-geoserver:oracle:WATERDEEL";
  String layerWegdeelSqlServer = "/app/default/layer/lyr:snapshot-geoserver:sqlserver:wegdeel";
  String layerOsmPolygonPostgis = "/app/default/layer/lyr:snapshot-geoserver:postgis:osm_polygon";
  String layerOsmPolygonPostgisEuropeApp = "/app/europe/layer/lyr:snapshot-geoserver:postgis:osm_polygon";
  String layerProxiedWithAuthInPublicApp = "/app/default/layer/lyr:bestuurlijkegebieden-proxied:Provinciegebied";
  String layerBegroeidTerreindeelWfs11 = "/app/default/layer/lyr:geoserver-wfs11:postgis:begroeidterreindeel";
  String layerBegroeidTerreindeelWfs20 = "/app/default/layer/lyr:geoserver-wfs20:postgis:begroeidterreindeel";
  String layerGemeentegebiedWfs = "/app/default/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied";
  String layerNwbWegvakkenWfs = "/app/default/layer/lyr:pdok-rws-nwbwegen:wegvakken";
  String layerGemeentegebiedWfs11 = "/app/default/layer/lyr:pdok-bestuurlijkegebieden-wfs11:Gemeentegebied";
  String layerKastSecuredWfs20 = "/app/secured/layer/lyr:geoserver-secured:secured:kast";
  String layerBegroeidTerreindeelOgcApiFeatures =
      "/app/default/layer/lyr:snapshot-geoserver-ogc-api-features:postgis:begroeidterreindeel";
  String layerKadastraalPerceel = "/app/default/layer/lyr:snapshot-geoserver:postgis:kadastraal_perceel";
}
