/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import ch.rasc.sse.eventbus.SseEventBus;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.Headers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.tailormap.api.configuration.TailormapConfig;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceProtocol;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.persistence.json.WMSStyle;
import tools.jackson.databind.json.JsonMapper;

class GeoServiceHelperTest {

  @Test
  void get_layer_legend_url_from_styles_does_not_modify_layer() {
    WMSStyle parentStyle = new WMSStyle().name("parent").legendUrl(URI.create("http://example.com/parent"));
    WMSStyle childStyle = new WMSStyle().name("child").legendUrl(URI.create("http://example.com/child"));

    GeoServiceLayer parent = new GeoServiceLayer()
        .id("0")
        .name("parent")
        .root(true)
        .styles(new ArrayList<>(List.of(parentStyle)))
        .children(new ArrayList<>(List.of("1")));
    // Child layer inherits the parent style, as in GeoServer capabilities
    GeoServiceLayer child = new GeoServiceLayer()
        .id("1")
        .name("child")
        .root(false)
        .styles(new ArrayList<>(List.of(parentStyle, childStyle)))
        .children(new ArrayList<>());

    GeoService service = new GeoService().setLayers(new ArrayList<>(List.of(parent, child)));

    int hashCodeBefore = child.hashCode();

    URI legendUrl = GeoServiceHelper.getLayerLegendUrlFromStyles(service, child);

    assertEquals(URI.create("http://example.com/child"), legendUrl);
    assertEquals(List.of(parentStyle, childStyle), child.getStyles(), "layer styles must not be modified");
    assertEquals(hashCodeBefore, child.hashCode(), "layer hashCode must not change");
  }

  @ParameterizedTest
  @CsvSource({
    "http://www.opengis.net/def/crs/EPSG/0/28992, EPSG:28992",
    "https://www.opengis.net/def/crs/EPSG/0/28992, EPSG:28992",
    "http://www.opengis.net/def/crs/EPSG/0/3857, EPSG:3857",
    "urn:ogc:def:crs:EPSG::28992, EPSG:28992",
    "urn:ogc:def:crs:EPSG:6.18.3:3857, EPSG:3857",
    "EPSG:28992, EPSG:28992",
    "epsg:28992, EPSG:28992",
    "http://www.opengis.net/def/crs/EPSG/0/900913, EPSG:3857",
    "EPSG:900913, EPSG:3857",
  })
  void to_epsg_code(String crs, String expected) {
    assertEquals(expected, GeoServiceHelper.toEpsgCode(crs));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "http://www.opengis.net/def/crs/OGC/1.3/CRS84",
        "http://www.opengis.net/def/crs/OGC/0/CRS84",
        "PROJCS[\"Amersfoort / RD New\"]",
        "http://www.opengis.net/def/crs/EPSG/0/",
        "http://example.com/def/crs/EPSG/0/28992",
        "EPSG:28992x"
      })
  void to_epsg_code_unsupported(String crs) {
    assertNull(GeoServiceHelper.toEpsgCode(crs));
  }

  private static GeoServiceHelper createHelper() {
    return new GeoServiceHelper(new TailormapConfig().setTimeout(5000), mock(SseEventBus.class), new JsonMapper());
  }

  private static MockResponse jsonResponse(String body) {
    return new MockResponse.Builder()
        .headers(new Headers(new String[] {"Content-Type", "application/json"}))
        .body(body)
        .build();
  }

  private static GeoService ogcApiTilesService(MockWebServer server) {
    return new GeoService()
        .setProtocol(GeoServiceProtocol.OGCAPITILES)
        .setTitle("Test tiles")
        .setUrl(server.url("/collections/test/map/tiles/NetherlandsRDNewQuad")
            .toString());
  }

  private static void assertSingleLayer(GeoService service, String expectedCrs) {
    assertEquals(1, service.getLayers().size());
    GeoServiceLayer layer = service.getLayers().getFirst();
    assertEquals("0", layer.getId());
    assertEquals("ogcapitiles", layer.getName());
    assertEquals("Test tiles", layer.getTitle());
    assertEquals(Set.of(expectedCrs), layer.getCrs());
    assertTrue(layer.getRoot());
    assertFalse(layer.getVirtual());
    assertFalse(layer.getQueryable());
  }

  @Test
  void load_ogc_api_tiles_crs_as_string() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(jsonResponse("""
{"title": "Test", "dataType": "map", "crs": "http://www.opengis.net/def/crs/EPSG/0/28992", "links": []}
"""));
      server.start();

      GeoService service = ogcApiTilesService(server);
      createHelper().loadServiceCapabilities(service);

      assertSingleLayer(service, "EPSG:28992");
    }
  }

  @Test
  void load_ogc_api_tiles_crs_as_object_with_uri() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(jsonResponse("""
{"dataType": "map", "crs": {"uri": "http://www.opengis.net/def/crs/EPSG/0/900913"}, "links": []}
"""));
      server.start();

      GeoService service = ogcApiTilesService(server);
      createHelper().loadServiceCapabilities(service);

      assertSingleLayer(service, "EPSG:3857");
    }
  }

  @Test
  void load_ogc_api_tiles_title_falls_back_to_url() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(jsonResponse("{\"crs\": \"EPSG:28992\"}"));
      server.start();

      GeoService service = ogcApiTilesService(server).setTitle(null);
      createHelper().loadServiceCapabilities(service);

      assertEquals(service.getUrl(), service.getLayers().getFirst().getTitle());
    }
  }

  @Test
  void load_ogc_api_tiles_sends_accept_header_and_no_authorization() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(jsonResponse("{\"crs\": \"EPSG:28992\"}"));
      server.start();

      GeoService service = ogcApiTilesService(server)
          .setAuthentication(new ServiceAuthentication()
              .method(ServiceAuthentication.MethodEnum.PASSWORD)
              .username("user")
              .password("secret"));
      createHelper().loadServiceCapabilities(service);

      RecordedRequest request = server.takeRequest(10, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("application/json", request.getHeaders().get("Accept"));
      assertNull(request.getHeaders().get("Authorization"));
    }
  }

  private static IOException assertLoadFails(MockResponse response) throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(response);
      server.start();

      GeoService service = ogcApiTilesService(server);
      return assertThrows(IOException.class, () -> createHelper().loadServiceCapabilities(service));
    }
  }

  @Test
  void load_ogc_api_tiles_html_response() throws Exception {
    IOException e = assertLoadFails(new MockResponse.Builder()
        .headers(new Headers(new String[] {"Content-Type", "text/html"}))
        .body("<html><body>Not a tileset</body></html>")
        .build());
    assertEquals("Not an OGC API - Tiles tileset: the response is not JSON", e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_not_found() throws Exception {
    IOException e = assertLoadFails(new MockResponse.Builder()
        .code(404)
        .body("{\"crs\": \"EPSG:28992\"}")
        .build());
    assertTrue(
        e.getMessage().startsWith("Error loading OGC API - Tiles tileset: "),
        "unexpected message: " + e.getMessage());
  }

  private static final String NO_CRS_MESSAGE = "Not an OGC API - Tiles tileset: no crs property with a URI";

  @Test
  void load_ogc_api_tiles_no_crs() throws Exception {
    IOException e = assertLoadFails(jsonResponse("{\"dataType\": \"map\", \"links\": []}"));
    assertEquals(NO_CRS_MESSAGE, e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_crs_wkt() throws Exception {
    IOException e = assertLoadFails(jsonResponse("{\"crs\": {\"wkt\": {}}}"));
    assertEquals(NO_CRS_MESSAGE, e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_tileset_list() throws Exception {
    IOException e = assertLoadFails(jsonResponse("""
{"links": [], "tilesets": [
{"dataType": "map", "links": [
{"rel": "self", "href": "https://example.com/map/tiles/WebMercatorQuad"},
{"rel": "http://www.opengis.net/def/rel/ogc/1.0/tiling-scheme", "href": "https://example.com/tileMatrixSets/WebMercatorQuad"}
]},
{"dataType": "map", "links": [{"rel": "self", "href": "https://example.com/map/tiles/EuropeanETRS89_LAEAQuad"}]}
]}
"""));
    assertEquals(
        "Not an OGC API - Tiles tileset but a list of tilesets, use the URL of one of these tilesets:"
            + " https://example.com/map/tiles/WebMercatorQuad, https://example.com/map/tiles/EuropeanETRS89_LAEAQuad",
        e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_empty_tileset_list() throws Exception {
    IOException e = assertLoadFails(jsonResponse("{\"links\": [], \"tilesets\": []}"));
    assertEquals("Not an OGC API - Tiles tileset but a list of tilesets", e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_json_array() throws Exception {
    IOException e = assertLoadFails(jsonResponse("[]"));
    assertEquals("Not an OGC API - Tiles tileset: the response is not a JSON object", e.getMessage());
  }

  @Test
  void load_ogc_api_tiles_unsupported_crs() throws Exception {
    IOException e = assertLoadFails(jsonResponse("{\"crs\": \"http://www.opengis.net/def/crs/OGC/1.3/CRS84\"}"));
    assertEquals(
        "Unsupported CRS in OGC API - Tiles tileset, only EPSG CRSes are supported:"
            + " http://www.opengis.net/def/crs/OGC/1.3/CRS84",
        e.getMessage());
  }
}
