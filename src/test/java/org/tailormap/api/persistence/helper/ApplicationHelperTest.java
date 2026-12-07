/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.json.AppContent;
import org.tailormap.api.persistence.json.AppTreeLayerNode;
import org.tailormap.api.persistence.json.Bounds;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceProtocol;
import org.tailormap.api.persistence.json.GeoServiceSettings;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.repository.GeoServiceRepository;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.security.AuthorisationService;
import org.tailormap.api.service.UploadsService;
import org.tailormap.api.viewer.model.AppLayer;
import org.tailormap.api.viewer.model.MapResponse;
import org.tailormap.api.viewer.model.TMCoordinateReferenceSystem;

@SpringBootTest(classes = ApplicationHelper.class)
class ApplicationHelperTest {

  @MockitoBean
  GeoServiceRepository geoServiceRepository;

  @MockitoBean
  GeoServiceHelper geoServiceHelper;

  @MockitoBean
  FeatureSourceRepository featureSourceRepository;

  @MockitoBean
  ConfigurationRepository configurationRepository;

  @MockitoBean
  ApplicationRepository applicationRepository;

  @MockitoBean
  EntityManager entityManager;

  @MockitoBean
  AuthorisationService authorisationService;

  @MockitoBean
  SearchIndexRepository searchIndexRepository;

  @MockitoBean
  UploadsService uploadsService;

  @Autowired
  ApplicationHelper applicationHelper;

  @Test
  void app_with_crs_rd() {
    Application a = new Application().setCrs("EPSG:28992");
    MapResponse mr = new MapResponse();
    applicationHelper.setCrsAndBounds(a, mr);
    TMCoordinateReferenceSystem crs = mr.getCrs();
    assertNotNull(crs);
    assertEquals("EPSG:28992", crs.getCode());
    assertEquals(StaticTestData.get("RDCrsWkt"), crs.getDefinition());
    assertEquals("m", crs.getUnit());

    // initial and max extent should be the CRS envelope
    assertEquals(a.getInitialExtent(), a.getMaxExtent());

    Bounds b = mr.getInitialExtent();
    assertEquals(284300.0254094796, b.getMaxx(), 0.1d, "approximate value should match");
    assertEquals(636981.7698870874, b.getMaxy(), 0.1d, "approximate value should match");
    assertEquals(634.5732789819012, b.getMinx(), 0.1d, "approximate value should match");
    assertEquals(306594.5543000576, b.getMiny(), 0.1d, "approximate value should match");
  }

  @Test
  void app_with_crs_3857() {
    Application a = new Application().setCrs("EPSG:3857");
    MapResponse mr = new MapResponse();
    applicationHelper.setCrsAndBounds(a, mr);
    TMCoordinateReferenceSystem crs = mr.getCrs();
    assertNotNull(crs);
    assertEquals("EPSG:3857", crs.getCode());
    assertEquals(StaticTestData.get("WebMercatorCrsWkt"), crs.getDefinition());
    assertEquals("m", crs.getUnit());

    // initial and max extent should be the CRS envelope
    assertEquals(a.getInitialExtent(), a.getMaxExtent());

    Bounds b = mr.getInitialExtent();
    assertEquals(20037508.342789244, b.getMaxx(), 0.1d, "approximate value should match");
    assertEquals(20048966.104014594, b.getMaxy(), 0.1d, "approximate value should match");
    assertEquals(-20037508.342789244, b.getMinx(), 0.1d, "approximate value should match");
    assertEquals(-20048966.1040146, b.getMiny(), 0.1d, "approximate value should match");
  }

  @Test
  void app_with_crs_4326() {
    Application a = new Application().setCrs("EPSG:4326");
    MapResponse mr = new MapResponse();
    applicationHelper.setCrsAndBounds(a, mr);
    TMCoordinateReferenceSystem crs = mr.getCrs();
    assertNotNull(crs);
    assertEquals("EPSG:4326", crs.getCode());
    assertEquals(StaticTestData.get("LonLatCrsWkt"), crs.getDefinition());
    assertEquals("deg", crs.getUnit());

    // initial and max extent should be the CRS envelope
    assertEquals(a.getInitialExtent(), a.getMaxExtent());

    Bounds b = mr.getInitialExtent();
    assertEquals(-180, b.getMiny(), 0.1d, "approximate value should match");
    assertEquals(180, b.getMaxy(), 0.1d, "approximate value should match");
    assertEquals(-90, b.getMinx(), 0.1d, "approximate value should match");
    assertEquals(90, b.getMaxx(), 0.1d, "approximate value should match");
  }

  @Test
  void ogc_api_tiles_layer_is_never_proxied_and_not_available_in_web_mercator() {
    String url = "https://example.com/collections/test/map/tiles/WebMercatorQuad";
    GeoService service = new GeoService()
        .setId("ogcapitiles-test")
        .setProtocol(GeoServiceProtocol.OGCAPITILES)
        .setTitle("Test tiles")
        .setUrl(url)
        // Even when proxying is enabled, which the admin doesn't allow for this protocol
        .setSettings(new GeoServiceSettings().useProxy(true))
        .setLayers(List.of(new GeoServiceLayer()
            .id("0")
            .root(true)
            .name("ogcapitiles")
            .title("Test tiles")
            // Even when the CRS is Web Mercator: 3D has not been tested yet
            .crs(Set.of("EPSG:3857"))
            .virtual(false)
            .queryable(false)));

    when(geoServiceRepository.findById("ogcapitiles-test")).thenReturn(Optional.of(service));
    when(authorisationService.userAllowedToViewGeoService(any())).thenReturn(true);
    when(authorisationService.userAllowedToViewGeoServiceLayer(any(), any()))
        .thenReturn(true);

    Application app = new Application()
        .setName("test")
        .setCrs("EPSG:3857")
        .setContentRoot(new AppContent()
            .addLayerNodesItem(new AppTreeLayerNode()
                .objectType("AppTreeLayerNode")
                .id("lyr:ogcapitiles-test:ogcapitiles")
                .serviceId("ogcapitiles-test")
                .layerName("ogcapitiles")
                .visible(true)));

    MapResponse mr = applicationHelper.toMapResponse(app);

    assertEquals(1, mr.getAppLayers().size());
    AppLayer appLayer = mr.getAppLayers().getFirst();
    assertNull(appLayer.getUrl(), "app layer must not have a proxy URL");
    assertFalse(appLayer.getWebMercatorAvailable());

    assertEquals(1, mr.getServices().size());
    assertEquals(url, mr.getServices().iterator().next().getUrl(), "service URL must be passed to the viewer");
    assertEquals(
        GeoServiceProtocol.OGCAPITILES,
        mr.getServices().iterator().next().getProtocol());
  }
}
