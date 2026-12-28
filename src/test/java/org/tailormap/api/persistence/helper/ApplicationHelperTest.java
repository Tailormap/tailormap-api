/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.json.Bounds;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceSettings;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.repository.GeoServiceRepository;
import org.tailormap.api.repository.SearchIndexRepository;
import org.tailormap.api.security.AuthorisationService;
import org.tailormap.api.service.UploadsService;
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
    assertEquals(-90, b.getMiny(), 0.1d, "approximate value should match");
    assertEquals(90, b.getMaxy(), 0.1d, "approximate value should match");
    assertEquals(-180, b.getMinx(), 0.1d, "approximate value should match");
    assertEquals(180, b.getMaxx(), 0.1d, "approximate value should match");
  }

  @Test
  void app_with_crs_3034() {
    Application a = new Application().setCrs("EPSG:3034");
    MapResponse mr = new MapResponse();
    applicationHelper.setCrsAndBounds(a, mr);
    TMCoordinateReferenceSystem crs = mr.getCrs();
    assertNotNull(crs);
    assertEquals("EPSG:3034", crs.getCode());
    assertEquals(StaticTestData.get("ETRS89extendedLCCEuropeWkt"), crs.getDefinition());
    assertEquals("m", crs.getUnit());

    // initial and max extent should be the CRS envelope
    assertEquals(a.getInitialExtent(), a.getMaxExtent());

    Bounds b = mr.getInitialExtent();
    assertEquals(-207470, b.getMiny(), 1d, "approximate value should match");
    assertEquals(-587060, b.getMinx(), 1d, "approximate value should match");
    assertEquals(7600887, b.getMaxx(), 1d, "approximate value should match");
    assertEquals(6860717, b.getMaxy(), 1d, "approximate value should match");
  }

  private static GeoService service(String... layerCrs) {
    return new GeoService()
        .setId("test-service")
        .setTitle("Test")
        .setSettings(new GeoServiceSettings())
        .setLayers(List.of(
            new GeoServiceLayer().id("0").root(true).crs(Set.of(layerCrs)),
            new GeoServiceLayer().id("1").root(false)));
  }

  private Application mockBaseApp() {
    Bounds extent = new Bounds().minx(130000d).miny(450000d).maxx(140000d).maxy(460000d);
    Application baseApp =
        new Application().setCrs("EPSG:28992").setInitialExtent(extent).setMaxExtent(extent);
    when(applicationRepository.findByName("base")).thenReturn(baseApp);
    return baseApp;
  }

  @Test
  void service_app_without_base_app_should_use_first_selected_crs_of_service() {
    when(configurationRepository.getSelectedCrsCodes()).thenReturn(List.of("EPSG:3034", "EPSG:28992", "EPSG:3857"));
    Application app =
        applicationHelper.getServiceApplication(null, null, service("EPSG:3857", "EPSG:28992", "EPSG:4326"));
    assertEquals("EPSG:28992", app.getCrs());
  }

  @Test
  void service_app_without_base_app_should_use_web_mercator_when_service_supports_no_selected_crs() {
    when(configurationRepository.getSelectedCrsCodes()).thenReturn(List.of("EPSG:28992"));
    assertEquals(
        "EPSG:3857",
        applicationHelper
            .getServiceApplication(null, null, service("EPSG:4326"))
            .getCrs());
  }

  @Test
  void service_app_should_use_crs_and_extents_of_base_app() {
    Bounds extent = mockBaseApp().getMaxExtent();
    for (String projection : new String[] {null, "EPSG:28992"}) {
      Application app = applicationHelper.getServiceApplication("base", projection, service("EPSG:3857"));
      assertEquals("EPSG:28992", app.getCrs());
      assertEquals(extent, app.getInitialExtent());
      assertEquals(extent, app.getMaxExtent());
    }
  }

  @Test
  void service_app_with_other_projection_should_not_use_extents_of_base_app() {
    mockBaseApp();
    Application app = applicationHelper.getServiceApplication("base", "EPSG:3857", service("EPSG:3857"));
    assertEquals("EPSG:3857", app.getCrs());
    assertNull(app.getInitialExtent());
    assertNull(app.getMaxExtent());
  }
}
