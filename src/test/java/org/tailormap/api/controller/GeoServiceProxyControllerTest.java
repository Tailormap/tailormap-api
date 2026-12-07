/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.json.AppLayerSettings;
import org.tailormap.api.persistence.json.AppTreeLayerNode;
import org.tailormap.api.persistence.json.FeatureTypeSettings;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceLayerSettings;
import org.tailormap.api.persistence.json.GeoServiceProtocol;
import org.tailormap.api.persistence.json.GeoServiceSettings;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.persistence.json.TMAttributeDescriptor;
import org.tailormap.api.persistence.json.TMAttributeType;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.security.AuthorisationService;

class GeoServiceProxyControllerTest {
  private static final String LAYER_NAME = "postgis:begroeidterreindeel";
  private static final String PASSTHROUGH_LAYER_NAME =
      "vw_t_gi_postgis:begroeidterreindeel_70cae9814c6144808f1c9bb921099794";

  private GeoServiceProxyController controller;
  private final GeoService service = new GeoService().setUrl("https://snapshot.tailormap.nl/geoserver/wms");
  private final GeoServiceLayer layer = new GeoServiceLayer().name(LAYER_NAME);

  @BeforeEach
  void setUp() {
    controller = new GeoServiceProxyController(null, null, null, Duration.ofSeconds(10), Duration.ofSeconds(60));
  }

  private static Map<String, String[]> params(String... keyValues) {
    Map<String, String[]> params = new LinkedHashMap<>();
    for (int i = 0; i < keyValues.length; i += 2) {
      String key = keyValues[i];
      String value = keyValues[i + 1];
      params.merge(key, new String[] {value}, (a, b) -> {
        String[] merged = new String[a.length + b.length];
        System.arraycopy(a, 0, merged, 0, a.length);
        System.arraycopy(b, 0, merged, a.length, b.length);
        return merged;
      });
    }
    return params;
  }

  private void assertAllowed(GeoServiceProtocol protocol, Map<String, String[]> params) {
    assertDoesNotThrow(() -> controller.checkOgcRequestParams(service, layer, protocol, params));
  }

  private void assertDenied(GeoServiceProtocol protocol, Map<String, String[]> params, String expectedMessage) {
    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> controller.checkOgcRequestParams(service, layer, protocol, params));
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
    assertEquals(expectedMessage, e.getReason());
  }

  private static Map<String, String[]> viewerGetMap(String layers) {
    // As requested by OpenLayers ImageWMS/TileWMS in the viewer
    return params(
        "SERVICE",
        "WMS",
        "VERSION",
        "1.3.0",
        "REQUEST",
        "GetMap",
        "FORMAT",
        "image/png",
        "TRANSPARENT",
        "TRUE",
        "LAYERS",
        layers,
        "STYLES",
        "",
        "WIDTH",
        "256",
        "HEIGHT",
        "256",
        "CRS",
        "EPSG:28992",
        "BBOX",
        "0,0,1000,1000");
  }

  @Test
  void wms_get_map_from_viewer_allowed() {
    assertAllowed(GeoServiceProtocol.WMS, viewerGetMap(LAYER_NAME));
  }

  @Test
  void wms_get_capabilities_allowed() {
    assertAllowed(GeoServiceProtocol.WMS, params("SERVICE", "WMS", "REQUEST", "GetCapabilities"));
    assertAllowed(GeoServiceProtocol.WMS, params("request", "getcapabilities", "VERSION", "1.1.1"));
  }

  @Test
  void wms_get_map_other_layer_denied() {
    assertDenied(
        GeoServiceProtocol.WMS,
        viewerGetMap("postgis:other_layer"),
        "Requested layer name does not match expected layer");
  }

  @Test
  void wms_get_map_without_layers_denied() {
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WMS", "REQUEST", "GetMap", "FORMAT", "image/png"),
        "Missing LAYERS parameter");
  }

  @Test
  void wms_get_map_lowercase_param_names() {
    assertAllowed(GeoServiceProtocol.WMS, params("service", "wms", "request", "getmap", "layers", LAYER_NAME));
    assertDenied(
        GeoServiceProtocol.WMS,
        params("service", "wms", "request", "getmap", "layers", "other"),
        "Requested layer name does not match expected layer");
  }

  @Test
  void wms_multiple_layers_denied() {
    assertDenied(
        GeoServiceProtocol.WMS,
        viewerGetMap(LAYER_NAME + ",postgis:other_layer"),
        "Multiple layers in LAYERS parameter not supported");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("REQUEST", "GetMap", "LAYERS", LAYER_NAME, "layers", "postgis:other_layer"),
        "Multiple layers in LAYERS parameter not supported");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("REQUEST", "GetMap", "LAYERS", LAYER_NAME, "LAYERS", "postgis:other_layer"),
        "Multiple layers in LAYERS parameter not supported");
  }

  @Test
  void wms_layer_param_on_get_map_checked() {
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("LAYER", new String[] {"postgis:other_layer"});
    assertDenied(GeoServiceProtocol.WMS, params, "Requested layer name does not match expected layer");
  }

  @Test
  void wms_get_feature_info_from_viewer_allowed() {
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("REQUEST", new String[] {"GetFeatureInfo"});
    params.put("QUERY_LAYERS", new String[] {LAYER_NAME});
    params.put("INFO_FORMAT", new String[] {"application/json"});
    params.put("FEATURE_COUNT", new String[] {"10"});
    params.put("I", new String[] {"50"});
    params.put("J", new String[] {"50"});
    assertAllowed(GeoServiceProtocol.WMS, params);
  }

  @Test
  void wms_get_feature_info_other_query_layer_denied() {
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("REQUEST", new String[] {"GetFeatureInfo"});
    params.put("QUERY_LAYERS", new String[] {"postgis:other_layer"});
    assertDenied(GeoServiceProtocol.WMS, params, "Requested layer name does not match expected layer");

    params.put("QUERY_LAYERS", new String[] {LAYER_NAME + ",postgis:other_layer"});
    assertDenied(GeoServiceProtocol.WMS, params, "Multiple layers in QUERY_LAYERS parameter not supported");

    params.remove("QUERY_LAYERS");
    assertDenied(GeoServiceProtocol.WMS, params, "Missing QUERY_LAYERS parameter");
  }

  @Test
  void wms_get_legend_graphic_from_viewer_allowed() {
    // As requested by OpenLayers ImageWMS.getLegendUrl() in the viewer
    assertAllowed(
        GeoServiceProtocol.WMS,
        params(
            "SERVICE",
            "WMS",
            "VERSION",
            "1.1.0",
            "REQUEST",
            "GetLegendGraphic",
            "FORMAT",
            "image/png",
            "LAYER",
            LAYER_NAME,
            "SLD_VERSION",
            "1.1.0",
            "SCALE",
            "1000"));
  }

  @Test
  void wms_get_legend_graphic_other_layer_denied() {
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WMS", "REQUEST", "GetLegendGraphic", "LAYER", "postgis:other_layer"),
        "Requested layer name does not match expected layer");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WMS", "REQUEST", "GetLegendGraphic"),
        "Missing LAYER parameter");
  }

  @Test
  void wms_sld_params_denied() {
    // Including GeoServer's STYLE_BODY and STYLE_URL, which are like SLD_BODY and SLD_URL for other style formats
    for (String sldParam : new String[] {"SLD", "SLD_BODY", "SLD_URL", "STYLE_BODY", "STYLE_URL"}) {
      Map<String, String[]> params = viewerGetMap(LAYER_NAME);
      params.put(sldParam.toLowerCase(Locale.ROOT), new String[] {"<StyledLayerDescriptor/>"});
      assertDenied(GeoServiceProtocol.WMS, params, sldParam + " parameter not allowed for proxied services");
    }
  }

  @Test
  void wms_filter_denied() {
    // An OGC filter can use functions which query other layers of the service (such as GeoServer's querySingle()),
    // and is not used by the viewer
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("filter", new String[] {"<Filter/>"});
    assertDenied(GeoServiceProtocol.WMS, params, "FILTER parameter not allowed for proxied services");
  }

  @Test
  void wms_cql_filter_only_for_geoserver() {
    // The viewer only sends CQL_FILTER to GeoServer
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("CQL_FILTER", new String[] {"class = 'boomteelt'"});
    assertAllowed(GeoServiceProtocol.WMS, params);

    GeoService mapServer = new GeoService().setUrl("https://example.com/cgi-bin/mapserv?map=/maps/public.map");
    assertThrows(
        ResponseStatusException.class,
        () -> controller.checkOgcRequestParams(mapServer, layer, GeoServiceProtocol.WMS, params));

    GeoService generic = new GeoService()
        .setUrl("https://example.com/geoserver/wms")
        .setSettings(new GeoServiceSettings().serverType(GeoServiceSettings.ServerTypeEnum.GENERIC));
    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> controller.checkOgcRequestParams(generic, layer, GeoServiceProtocol.WMS, params));
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
    assertEquals("CQL_FILTER parameter only allowed for GeoServer", e.getReason());
  }

  @Test
  void wms_cql_filter_functions_querying_other_layers_denied() {
    // GeoServer's querySingle() and queryCollection() can read other layers of the service with the credentials of
    // the service. GeoTools doesn't know these functions, so the filter is invalid.
    for (String filter : List.of(
        "querySingle('postgis:other_layer', 'secret', 'INCLUDE') = 'x'",
        "class = 'boomteelt' AND queryCollection('postgis:other_layer', 'secret', 'INCLUDE') IS NOT NULL",
        "QUERYSINGLE('postgis:other_layer', 'secret', 'INCLUDE') = 'x'")) {
      Map<String, String[]> params = viewerGetMap(LAYER_NAME);
      params.put("CQL_FILTER", new String[] {filter});
      assertDenied(GeoServiceProtocol.WMS, params, "CQL_FILTER parameter is invalid");
    }

    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("CQL_FILTER", new String[] {"class = "});
    assertDenied(GeoServiceProtocol.WMS, params, "CQL_FILTER parameter is invalid");
  }

  @Test
  void wms_multiple_cql_filters_denied() {
    // Only the checked filter may be sent, the proxied service may use another one (parameter names are
    // case-insensitive)
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("CQL_FILTER", new String[] {"class = 'boomteelt'"});
    params.put("cql_filter", new String[] {"querySingle('postgis:other_layer', 'secret', 'INCLUDE') = 'x'"});
    assertDenied(GeoServiceProtocol.WMS, params, "Multiple CQL_FILTER parameters not supported");

    params.remove("cql_filter");
    params.put("CQL_FILTER", new String[] {"class = 'boomteelt'", "class = 'other'"});
    assertDenied(GeoServiceProtocol.WMS, params, "Multiple CQL_FILTER parameters not supported");

    params.remove("CQL_FILTER");
    params.put("cql_filter", new String[] {"class = 'boomteelt'"});
    assertAllowed(GeoServiceProtocol.WMS, params);
  }

  private static TMFeatureType featureTypeWithHiddenAttribute() {
    return new TMFeatureType()
        .setName(LAYER_NAME)
        .setDefaultGeometryAttribute("geom")
        .setAttributes(List.of(
            new TMAttributeDescriptor().name("class").type(TMAttributeType.STRING),
            new TMAttributeDescriptor().name("secret").type(TMAttributeType.STRING),
            new TMAttributeDescriptor().name("geom").type(TMAttributeType.GEOMETRY)))
        .setSettings(new FeatureTypeSettings().addHideAttributesItem("secret"));
  }

  private static void assertFeatureTypeParamsDenied(
      TMFeatureType featureType, Map<String, String[]> params, String expectedMessage) {
    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> GeoServiceProxyController.checkFeatureTypeRequestParams(
            featureType, new AppLayerSettings(), params));
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
    assertEquals(expectedMessage, e.getReason());
  }

  @Test
  void get_feature_info_denied_for_layer_with_feature_type() {
    // The viewer uses the features API for a layer with a feature type, which restricts attribute access
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    params.put("REQUEST", new String[] {"GetFeatureInfo"});
    params.put("QUERY_LAYERS", new String[] {LAYER_NAME});
    // Also without hidden attributes
    assertFeatureTypeParamsDenied(
        new TMFeatureType().setName(LAYER_NAME),
        params,
        "GetFeatureInfo not allowed for proxied layer with a feature type");

    Map<String, String[]> wmtsParams = viewerGetTile(LAYER_NAME);
    wmtsParams.put("Request", new String[] {"GetFeatureInfo"});
    assertFeatureTypeParamsDenied(
        featureTypeWithHiddenAttribute(),
        wmtsParams,
        "GetFeatureInfo not allowed for proxied layer with a feature type");

    // Without a feature type the viewer uses GetFeatureInfo
    assertDoesNotThrow(
        () -> GeoServiceProxyController.checkFeatureTypeRequestParams(null, new AppLayerSettings(), params));
  }

  @Test
  void cql_filter_attributes_checked_for_layer_with_feature_type() {
    Map<String, String[]> params = viewerGetMap(LAYER_NAME);
    for (String filter :
        List.of("class = 'boomteelt'", "INTERSECTS(geom, SRID=28992;POINT(100000 400000))", "IN ('x.1')")) {
      params.put("CQL_FILTER", new String[] {filter});
      assertDoesNotThrow(() -> GeoServiceProxyController.checkFeatureTypeRequestParams(
          featureTypeWithHiddenAttribute(), new AppLayerSettings(), params));
    }

    for (String filter : List.of("secret = 'x'", "does_not_exist = 1", "class = 'boomteelt' OR secret LIKE 'a%'")) {
      params.put("CQL_FILTER", new String[] {filter});
      assertFeatureTypeParamsDenied(featureTypeWithHiddenAttribute(), params, "CQL_FILTER parameter is invalid");
    }

    // Hidden in the app layer settings
    params.put("CQL_FILTER", new String[] {"class = 'boomteelt'"});
    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> GeoServiceProxyController.checkFeatureTypeRequestParams(
            featureTypeWithHiddenAttribute(),
            new AppLayerSettings().hideAttributes(List.of("class")),
            params));
    assertEquals("CQL_FILTER parameter is invalid", e.getReason());

    // Without a feature type Tailormap does not restrict attributes
    params.put("CQL_FILTER", new String[] {"secret = 'x'"});
    assertDoesNotThrow(
        () -> GeoServiceProxyController.checkFeatureTypeRequestParams(null, new AppLayerSettings(), params));
  }

  @Test
  void unsupported_request_denied() {
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WMS", "VERSION", "1.1.1", "LAYERS", LAYER_NAME),
        "Missing or unsupported REQUEST parameter for proxy protocol");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("REQUEST", "DescribeLayer", "LAYERS", LAYER_NAME),
        "Missing or unsupported REQUEST parameter for proxy protocol");
    assertDenied(
        GeoServiceProtocol.WMTS,
        params("REQUEST", "GetMap", "LAYERS", LAYER_NAME),
        "Missing or unsupported REQUEST parameter for proxy protocol");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("REQUEST", "GetCapabilities", "request", "GetMap"),
        "Multiple REQUEST parameters not supported");
  }

  @Test
  void other_service_denied() {
    // For example when the service URL is a GeoServer OWS endpoint
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WFS", "REQUEST", "GetCapabilities"),
        "Invalid SERVICE parameter for proxy protocol");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("SERVICE", "WFS", "REQUEST", "GetFeature", "TYPENAMES", "postgis:other_layer"),
        "Invalid SERVICE parameter for proxy protocol");
    assertDenied(
        GeoServiceProtocol.WMS,
        params("REQUEST", "GetFeature", "TYPENAMES", "postgis:other_layer"),
        "Missing or unsupported REQUEST parameter for proxy protocol");
  }

  private static Map<String, String[]> viewerGetTile(String layer) {
    // As requested by OpenLayers WMTS source with KVP request encoding in the viewer
    return params(
        "layer",
        layer,
        "style",
        "default",
        "tilematrixset",
        "rd",
        "Service",
        "WMTS",
        "Request",
        "GetTile",
        "Version",
        "1.0.0",
        "Format",
        "image/png",
        "TileMatrix",
        "4",
        "TileCol",
        "8",
        "TileRow",
        "7");
  }

  @Test
  void wmts_get_tile_from_viewer_allowed() {
    assertAllowed(GeoServiceProtocol.WMTS, viewerGetTile(LAYER_NAME));
  }

  @Test
  void wmts_get_capabilities_from_viewer_allowed() {
    assertAllowed(GeoServiceProtocol.WMTS, params("REQUEST", "GetCapabilities", "SERVICE", "WMTS"));
  }

  @Test
  void wmts_get_tile_other_layer_denied() {
    assertDenied(
        GeoServiceProtocol.WMTS,
        viewerGetTile("other_layer"),
        "Requested layer name does not match expected layer");
  }

  @Test
  void wmts_get_tile_hidpi_substitute_layer_allowed() {
    GeoService hiDpiService = new GeoService()
        .setUrl("https://www.openbasiskaart.nl/mapcache/wmts")
        .setSettings(new GeoServiceSettings()
            .layerSettings(
                Map.of(LAYER_NAME, new GeoServiceLayerSettings().hiDpiSubstituteLayer("osm-hq"))));

    // As requested by the viewer on a hi-DPI screen
    assertDoesNotThrow(() -> controller.checkOgcRequestParams(
        hiDpiService, layer, GeoServiceProtocol.WMTS, viewerGetTile("osm-hq")));

    ResponseStatusException e = assertThrows(
        ResponseStatusException.class,
        () -> controller.checkOgcRequestParams(
            hiDpiService, layer, GeoServiceProtocol.WMTS, viewerGetTile("other_layer")));
    assertEquals("Requested layer name does not match expected layer", e.getReason());

    // WMS layers don't have a hi-DPI substitute layer
    e = assertThrows(
        ResponseStatusException.class,
        () -> controller.checkOgcRequestParams(
            hiDpiService, layer, GeoServiceProtocol.WMS, viewerGetMap("osm-hq")));
    assertEquals("Requested layer name does not match expected layer", e.getReason());
  }

  @Test
  void wmts_get_tile_without_layer_denied() {
    Map<String, String[]> params = viewerGetTile(LAYER_NAME);
    params.remove("layer");
    assertDenied(GeoServiceProtocol.WMTS, params, "Missing LAYER parameter");
  }

  @Test
  void wmts_get_feature_info_other_layer_denied() {
    Map<String, String[]> params = viewerGetTile("other_layer");
    params.put("Request", new String[] {"GetFeatureInfo"});
    assertDenied(GeoServiceProtocol.WMTS, params, "Requested layer name does not match expected layer");
  }

  @Test
  void wmts_service_param_must_match() {
    Map<String, String[]> params = viewerGetTile(LAYER_NAME);
    params.put("Service", new String[] {"WMS"});
    assertDenied(GeoServiceProtocol.WMTS, params, "Invalid SERVICE parameter for proxy protocol");
  }

  @Test
  void passthrough_layer_patterns() {
    Map<String, String[]> getFeatureInfo = viewerGetMap(PASSTHROUGH_LAYER_NAME);
    getFeatureInfo.put("REQUEST", new String[] {"GetFeatureInfo"});
    getFeatureInfo.put("QUERY_LAYERS", new String[] {PASSTHROUGH_LAYER_NAME});
    Map<String, String[]> getLegendGraphic = params("REQUEST", "GetLegendGraphic", "LAYER", PASSTHROUGH_LAYER_NAME);

    // Not allowed without configuration
    assertDenied(
        GeoServiceProtocol.WMS,
        viewerGetMap(PASSTHROUGH_LAYER_NAME),
        "Requested layer name does not match expected layer");

    ReflectionTestUtils.setField(
        controller, "proxyLayerPassthroughPatterns", Set.of("vw_t_gi_%s_[a-fA-F0-9]{32}", "test_%s_.*"));
    assertAllowed(GeoServiceProtocol.WMS, viewerGetMap(PASSTHROUGH_LAYER_NAME));
    assertAllowed(GeoServiceProtocol.WMS, getFeatureInfo);
    assertAllowed(GeoServiceProtocol.WMS, getLegendGraphic);
    assertDenied(
        GeoServiceProtocol.WMS,
        viewerGetMap("vw_t_gi_postgis:other_layer_70cae9814c6144808f1c9bb921099794"),
        "Requested layer name does not match expected layer");

    ReflectionTestUtils.setField(
        controller, "proxyPassthroughHostNames", Set.of("localhost", "SNAPSHOT.tailormap.nl"));
    assertAllowed(GeoServiceProtocol.WMS, getFeatureInfo);

    ReflectionTestUtils.setField(controller, "proxyPassthroughHostNames", Set.of("localhost"));
    assertDenied(
        GeoServiceProtocol.WMS,
        getFeatureInfo,
        "Requested service hostname does not match allowed hostnames for layer passthrough");
    // The hostname is only checked for passthrough layer names
    assertAllowed(GeoServiceProtocol.WMS, viewerGetMap(LAYER_NAME));
  }

  @Test
  void legend_request_params() {
    // As requested by the viewer for a legendImageUrl with a proxied legend
    assertDoesNotThrow(() -> GeoServiceProxyController.checkLegendRequestParams(params(
        "STYLE",
        "purple_polygon",
        "SCALE",
        "1000",
        "LANGUAGE",
        "nl",
        "LEGEND_OPTIONS",
        "fontAntiAliasing:true")));

    for (String param : new String[] {"LAYER", "layer", "LAYERS", "QUERY_LAYERS", "SLD", "SLD_BODY", "sld_url"}) {
      ResponseStatusException e = assertThrows(
          ResponseStatusException.class,
          () -> GeoServiceProxyController.checkLegendRequestParams(params(param, "postgis:other_layer")));
      assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
    }
  }

  @Test
  void add_legend_request_params() {
    URI legendURI = URI.create("https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic"
        + "&format=image%2Fpng&width=20&height=20&layer=postgis%3Abegroeidterreindeel&style=green");
    URI result = GeoServiceProxyController.addLegendRequestParams(
        legendURI,
        params(
            "STYLE",
            "purple polygon",
            "SCALE",
            "1000",
            "SERVICE",
            "WFS",
            "REQUEST",
            "GetFeature",
            "LANGUAGE",
            "nl"));
    assertEquals(
        URI.create("https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic&format=image%2Fpng"
            + "&width=20&height=20&layer=postgis%3Abegroeidterreindeel&STYLE=purple%20polygon&SCALE=1000"
            + "&LANGUAGE=nl"),
        result);
  }

  @Test
  void add_legend_request_params_from_viewer() {
    // All parameters the viewer adds to a proxied legend URL, with case-insensitive parameter names
    URI legendURI = URI.create("https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic"
        + "&format=image%2Fpng&layer=postgis%3Abegroeidterreindeel&style=green");
    URI result = GeoServiceProxyController.addLegendRequestParams(
        legendURI,
        params(
            "STYLE",
            "purple_polygon",
            "SCALE",
            "1000",
            "language",
            "nl",
            "LEGEND_OPTIONS",
            "fontAntiAliasing:true;dpi:180",
            "MAP_RESOLUTION",
            "144"));
    assertEquals(
        URI.create("https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic&format=image%2Fpng"
            + "&layer=postgis%3Abegroeidterreindeel&STYLE=purple_polygon&SCALE=1000&language=nl"
            + "&LEGEND_OPTIONS=fontAntiAliasing%3Atrue%3Bdpi%3A180&MAP_RESOLUTION=144"),
        result);
  }

  @Test
  void add_legend_request_params_map_not_overridden() {
    // A request can't change the MapServer (or QGIS Server) MAP parameter of the legend URL from the capabilities
    // to get a legend from another map file with the credentials of the service
    URI legendURI = URI.create("https://example.com/cgi-bin/mapserv?map=/maps/public.map&SERVICE=WMS"
        + "&REQUEST=GetLegendGraphic&FORMAT=image%2Fpng&LAYER=roads");
    URI result = GeoServiceProxyController.addLegendRequestParams(
        legendURI, params("MAP", "/maps/secret.map", "MAP_RESOLUTION", "144"));
    assertEquals(
        URI.create("https://example.com/cgi-bin/mapserv?map=/maps/public.map&SERVICE=WMS"
            + "&REQUEST=GetLegendGraphic&FORMAT=image%2Fpng&LAYER=roads&MAP_RESOLUTION=144"),
        result);

    // Also not added when the legend URL doesn't have it
    legendURI = URI.create(
        "https://example.com/wms?SERVICE=WMS&REQUEST=GetLegendGraphic&FORMAT=image%2Fpng&LAYER=roads");
    assertEquals(
        legendURI,
        GeoServiceProxyController.addLegendRequestParams(legendURI, params("map", "/maps/secret.map")));
  }

  @Test
  void add_legend_request_params_unknown_params_ignored() {
    URI legendURI = URI.create(
        "https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic&format=image%2Fpng&layer=roads");
    URI result = GeoServiceProxyController.addLegendRequestParams(
        legendURI, params("SCALE", "1000", "CACHE", "1764255600000", "FOO", "bar", "format", "image/svg"));
    assertEquals(
        URI.create("https://example.com/geoserver/wms?service=WMS&request=GetLegendGraphic&format=image%2Fpng"
            + "&layer=roads&SCALE=1000"),
        result);
  }

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void build_ogc_proxy_request_params() {
    String originalUrl = "https://service/path1?param=abc";
    String requestUrl = "https://api/path2?request=GetMap&other=value";
    assertEquals(
        UriComponentsBuilder.fromUriString("https://service/path1?request=GetMap&other=value&param=abc")
            .build(),
        getProxyUrl(originalUrl, requestUrl),
        "bad proxy params");

    // Request parameters take precedence over service URL parameters (case-insensitive), except MAP
    originalUrl = "https://service/path1?param=abc&REQUEST=GetCapabilities&original=value";
    requestUrl = "https://api/path2?request=GetMap&PARAM=xyz";
    assertEquals(
        UriComponentsBuilder.fromUriString("https://service/path1?request=GetMap&PARAM=xyz&original=value")
            .build(),
        getProxyUrl(originalUrl, requestUrl),
        "bad proxy params");

    originalUrl = "https://service/cgi-bin/mapserv?map=/maps/public.map";
    requestUrl = "https://api/path2?REQUEST=GetMap&MAP=/maps/secret.map";
    assertEquals(
        UriComponentsBuilder.fromUriString(
                "https://service/cgi-bin/mapserv?REQUEST=GetMap&map=/maps/public.map")
            .build(),
        getProxyUrl(originalUrl, requestUrl),
        "bad proxy params");

    // The MAP parameter from the request is never used, also when the service URL has none (MapServer with the
    // MS_MAPFILE environment variable, or QGIS Server with QGIS_PROJECT_FILE)
    originalUrl = "https://service/cgi-bin/mapserv";
    requestUrl = "https://api/path2?REQUEST=GetMap&map=/maps/secret.map&LAYERS=roads";
    assertEquals(
        UriComponentsBuilder.fromUriString("https://service/cgi-bin/mapserv?REQUEST=GetMap&LAYERS=roads")
            .build(),
        getProxyUrl(originalUrl, requestUrl),
        "bad proxy params");
  }

  private static UriComponents getProxyUrl(String originalUrl, String requestUrl) {
    UriComponentsBuilder uriComponentsBuilder = UriComponentsBuilder.fromUriString(originalUrl);
    uriComponentsBuilder.replaceQueryParams(GeoServiceProxyController.buildOgcProxyRequestParams(
        getUrlParams(originalUrl), getUrlParams(requestUrl)));
    return uriComponentsBuilder.build();
  }

  private static MultiValueMap<String, String> getUrlParams(String url) {
    return UriComponentsBuilder.fromUriString(url).build().getQueryParams();
  }

  private static final String PROXIED_LAYER_NAME = "layer";

  private static GeoServiceProxyController controller(Duration requestTimeout) {
    return new GeoServiceProxyController(
        mock(AuthorisationService.class),
        mock(FeatureSourceRepository.class),
        mock(PlatformTransactionManager.class),
        Duration.ofSeconds(5),
        requestTimeout);
  }

  private static GeoService wmsService(String url) {
    return new GeoService()
        .setId("test-wms")
        .setProtocol(GeoServiceProtocol.WMS)
        .setUrl(url)
        .setSettings(new GeoServiceSettings().useProxy(true));
  }

  private static GeoServiceLayer layer() {
    return new GeoServiceLayer()
        .id("0")
        .name(PROXIED_LAYER_NAME)
        .root(true)
        .styles(new ArrayList<>())
        .children(new ArrayList<>());
  }

  private static MockHttpServletRequest getMapRequest() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/proxy/wms");
    request.addParameter("REQUEST", "GetMap");
    request.addParameter("LAYERS", PROXIED_LAYER_NAME);
    return request;
  }

  private static ResponseStatusException proxyError(
      GeoServiceProxyController controller,
      GeoService service,
      GeoServiceProtocol protocol,
      MockHttpServletRequest request) {
    return assertThrows(
        ResponseStatusException.class,
        () -> controller.proxy(new Application(), null, service, layer(), protocol, request));
  }

  @Test
  void proxy_success() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .addHeader("Content-Type", "image/png")
          .addHeader("Cache-Control", "max-age=60")
          .addHeader("X-Not-Passed-Through", "x")
          .body("png")
          .build());
      server.start();

      ResponseEntity<?> response = controller(Duration.ofSeconds(5))
          .proxy(
              new Application(),
              null,
              wmsService(server.url("/wms").toString()),
              layer(),
              GeoServiceProtocol.WMS,
              getMapRequest());

      assertEquals(HttpStatus.OK, response.getStatusCode());
      assertEquals("image/png", response.getHeaders().getFirst("Content-Type"));
      assertEquals("max-age=60", response.getHeaders().getFirst("Cache-Control"));
      assertFalse(response.getHeaders().containsHeader("X-Not-Passed-Through"));
      assertEquals("same-origin", response.getHeaders().getFirst("Cross-Origin-Resource-Policy"));
      assertEquals("sandbox", response.getHeaders().getFirst("Content-Security-Policy"));
      assertEquals("GetMap", server.takeRequest().getUrl().queryParameter("REQUEST"));
    }
  }

  private static ResponseEntity<?> proxyResponse(MockResponse upstreamResponse, MockHttpServletRequest request)
      throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(upstreamResponse);
      server.start();
      return controller(Duration.ofSeconds(5))
          .proxy(
              new Application(),
              null,
              wmsService(server.url("/wms").toString()),
              layer(),
              GeoServiceProtocol.WMS,
              request);
    }
  }

  private static void logIn() {
    SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", null, "ROLE_USER"));
  }

  @Test
  void public_cache_control_kept_for_anonymous_user() throws Exception {
    SecurityContextHolder.getContext()
        .setAuthentication(new AnonymousAuthenticationToken(
            "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
    ResponseEntity<?> response = proxyResponse(
        new MockResponse.Builder()
            .addHeader("Content-Type", "image/png")
            .addHeader("Cache-Control", "public, max-age=60")
            .body("png")
            .build(),
        getMapRequest());
    assertEquals("public, max-age=60", response.getHeaders().getFirst("Cache-Control"));
  }

  @Test
  void public_cache_control_made_private_for_logged_in_user() throws Exception {
    logIn();
    ResponseEntity<?> response = proxyResponse(
        new MockResponse.Builder()
            .addHeader("Content-Type", "image/png")
            .addHeader("Cache-Control", "public, max-age=60, s-maxage=600")
            .body("png")
            .build(),
        getMapRequest());
    assertEquals(List.of("private, max-age=60"), response.getHeaders().get("Cache-Control"));
  }

  @Test
  void missing_cache_control_made_private_for_logged_in_user() throws Exception {
    logIn();
    ResponseEntity<?> response = proxyResponse(
        new MockResponse.Builder()
            .addHeader("Content-Type", "image/png")
            .addHeader("Last-Modified", "Mon, 30 Nov 2026 12:00:00 GMT")
            .body("png")
            .build(),
        getMapRequest());
    assertEquals("private", response.getHeaders().getFirst("Cache-Control"));
  }

  @Test
  void private_cache_control() {
    assertEquals("private", GeoServiceProxyController.privateCacheControl(List.of()));
    assertEquals(
        "private, max-age=60, must-revalidate",
        GeoServiceProxyController.privateCacheControl(
            List.of("PUBLIC, max-age=60", "S-MAXAGE=600,must-revalidate")));
    assertEquals(
        "private, no-store",
        GeoServiceProxyController.privateCacheControl(List.of("private=\"Set-Cookie\", no-store")));
    // A quoted argument may contain a comma, which does not separate directives
    assertEquals(
        "private, max-age=60",
        GeoServiceProxyController.privateCacheControl(List.of("private=\"Set-Cookie, X-Foo\", max-age=60")));
    // Arguments other than delta-seconds keep the quoted-string form
    assertEquals(
        "private, no-cache=\"Set-Cookie, X-Foo\", max-age=60",
        GeoServiceProxyController.privateCacheControl(
            List.of("no-cache=\"Set-Cookie, X-Foo\", max-age=\"60\"")));
    assertEquals("private", GeoServiceProxyController.privateCacheControl(List.of(" , ")));
  }

  @Test
  void missing_content_type_is_octet_stream() throws Exception {
    ResponseEntity<?> response =
        proxyResponse(new MockResponse.Builder().body("data").build(), getMapRequest());
    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(MediaType.APPLICATION_OCTET_STREAM, response.getHeaders().getContentType());
  }

  @Test
  void connection_refused_is_bad_gateway_without_credentials_in_message() throws Exception {
    String url;
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      url = server.url("/wms").toString() + "?token=secret";
    }
    // The server is closed now, so the connection is refused
    ResponseStatusException e =
        proxyError(controller(Duration.ofSeconds(5)), wmsService(url), GeoServiceProtocol.WMS, getMapRequest());
    assertEquals(HttpStatus.BAD_GATEWAY, e.getStatusCode());
    assertNotNull(e.getReason());
    assertTrue(e.getReason().startsWith("Error proxying request to service at http://"), e.getReason());
    assertFalse(e.getReason().contains("secret"), e.getReason());
    assertFalse(e.getReason().contains("?"), e.getReason());
  }

  @Test
  void slow_service_is_gateway_timeout() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headersDelay(5, TimeUnit.SECONDS)
          .body("too late")
          .build());
      server.start();

      ResponseStatusException e = proxyError(
          controller(Duration.ofMillis(200)),
          wmsService(server.url("/wms").toString()),
          GeoServiceProtocol.WMS,
          getMapRequest());
      assertEquals(HttpStatus.GATEWAY_TIMEOUT, e.getStatusCode());
      assertNotNull(e.getReason());
      assertTrue(e.getReason().startsWith("Timeout proxying request to service at "), e.getReason());
    }
  }

  @Test
  void interrupted_proxy_request_keeps_interrupt_flag() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .headersDelay(5, TimeUnit.SECONDS)
          .body("too late")
          .build());
      server.start();

      Thread.currentThread().interrupt();
      try {
        ResponseStatusException e = proxyError(
            controller(Duration.ofSeconds(10)),
            wmsService(server.url("/wms").toString()),
            GeoServiceProtocol.WMS,
            getMapRequest());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
      } finally {
        // Also clears the flag for other tests
        assertTrue(Thread.interrupted(), "interrupt flag should be set again");
      }
    }
  }

  @Test
  void invalid_request_header_is_bad_request() {
    MockHttpServletRequest request = getMapRequest();
    request.addHeader("Referer", "http://example.com/\nX-Injected: true");
    ResponseStatusException e = proxyError(
        controller(Duration.ofSeconds(5)), wmsService("http://localhost/wms"), GeoServiceProtocol.WMS, request);
    assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
  }

  @Test
  void invalid_service_url_is_reported() {
    ResponseStatusException e = proxyError(
        controller(Duration.ofSeconds(5)),
        wmsService("http://localhost/wms?param=a b"),
        GeoServiceProtocol.WMS,
        getMapRequest());
    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, e.getStatusCode());
    assertNotNull(e.getReason());
    assertTrue(e.getReason().startsWith("Invalid URL for proxying layer \"layer\""), e.getReason());
  }

  @Test
  void no_legend_url_is_not_found() {
    ResponseStatusException e = proxyError(
        controller(Duration.ofSeconds(5)),
        wmsService("http://localhost/wms"),
        GeoServiceProtocol.LEGEND,
        new MockHttpServletRequest("GET", "/proxy/legend"));
    assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
    assertEquals("No legend URL for layer \"layer\"", e.getReason());
  }

  @Test
  void not_modified_when_service_ignores_conditional_request() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .addHeader("Content-Type", "image/png")
          .addHeader("ETag", "\"tile-1\"")
          .addHeader("Cache-Control", "max-age=60")
          .body("png")
          .build());
      server.start();

      MockHttpServletRequest request = getMapRequest();
      request.addHeader("If-None-Match", "\"tile-1\"");
      ResponseEntity<?> response = controller(Duration.ofSeconds(5))
          .proxy(
              new Application(),
              null,
              wmsService(server.url("/wms").toString()),
              layer(),
              GeoServiceProtocol.WMS,
              request);

      assertEquals(HttpStatus.NOT_MODIFIED, response.getStatusCode());
      assertEquals("\"tile-1\"", response.getHeaders().getETag());
      assertEquals("max-age=60", response.getHeaders().getFirst("Cache-Control"));
      assertEquals("same-origin", response.getHeaders().getFirst("Cross-Origin-Resource-Policy"));
      assertEquals("sandbox", response.getHeaders().getFirst("Content-Security-Policy"));
      assertNull(response.getBody());
      assertEquals("\"tile-1\"", server.takeRequest().getHeaders().get("If-None-Match"));
    }
  }

  @Test
  void request_param_name_with_special_characters_is_encoded() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder().body("ok").build());
      server.start();

      MockHttpServletRequest request = getMapRequest();
      request.addParameter("vendor param", "a b+c");
      ResponseEntity<?> response = controller(Duration.ofSeconds(5))
          .proxy(
              new Application(),
              null,
              wmsService(server.url("/wms").toString()),
              layer(),
              GeoServiceProtocol.WMS,
              request);

      assertEquals(HttpStatus.OK, response.getStatusCode());
      assertEquals("a b+c", server.takeRequest().getUrl().queryParameter("vendor param"));
    }
  }

  @Test
  void upstream_unauthorized_is_bad_gateway() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse.Builder()
          .code(401)
          .addHeader("WWW-Authenticate", "Basic realm=\"geoserver\"")
          .body("Unauthorized")
          .build());
      server.start();

      GeoService service = wmsService(server.url("/wms").toString())
          .setAuthentication(new ServiceAuthentication()
              .method(ServiceAuthentication.MethodEnum.PASSWORD)
              .username("user")
              .password("wrong"));
      ResponseStatusException e =
          proxyError(controller(Duration.ofSeconds(5)), service, GeoServiceProtocol.WMS, getMapRequest());
      assertEquals(HttpStatus.BAD_GATEWAY, e.getStatusCode());
      assertEquals("Proxied service test-wms did not accept the configured credentials", e.getReason());
      assertNotNull(server.takeRequest().getHeaders().get("Authorization"));
    }
  }

  @Test
  void uri_for_logging_has_no_user_info_or_query() {
    assertEquals(
        "https://example.com:8443/geoserver/wms",
        GeoServiceProxyController.withoutUserInfoAndQuery(
            URI.create("https://user:pass@example.com:8443/geoserver/wms?apikey=secret#frag")));
  }

  @Test
  void ogc_api_tiles_proxy_refused() {
    GeoService ogcApiTilesService = new GeoService()
        .setProtocol(GeoServiceProtocol.OGCAPITILES)
        .setUrl("https://example.com/collections/test/map/tiles/NetherlandsRDNewQuad")
        .setSettings(new GeoServiceSettings().useProxy(true));
    GeoServiceLayer ogcApiTilesLayer = new GeoServiceLayer().name("ogcapitiles");

    // Also the legend proxy, which checks the service protocol and not the protocol from the request path
    for (GeoServiceProtocol protocol : List.of(GeoServiceProtocol.OGCAPITILES, GeoServiceProtocol.LEGEND)) {
      ResponseStatusException e = assertThrows(
          ResponseStatusException.class,
          () -> controller.proxy(
              new Application(),
              new AppTreeLayerNode(),
              ogcApiTilesService,
              ogcApiTilesLayer,
              protocol,
              new MockHttpServletRequest()));
      assertEquals(HttpStatus.NOT_IMPLEMENTED, e.getStatusCode(), "protocol " + protocol);
    }
  }
}
