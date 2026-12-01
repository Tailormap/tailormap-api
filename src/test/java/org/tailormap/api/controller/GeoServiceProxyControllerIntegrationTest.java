/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.TestUrls.layerProxiedWithAuthInPublicApp;

import com.github.romankh3.image.comparison.ImageComparison;
import com.github.romankh3.image.comparison.ImageComparisonUtil;
import com.github.romankh3.image.comparison.model.ImageComparisonResult;
import com.github.romankh3.image.comparison.model.ImageComparisonState;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import javax.imageio.ImageIO;
import org.gaul.modernizer_maven_annotations.SuppressModernizer;
import org.hamcrest.Description;
import org.hamcrest.TypeSafeMatcher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.Issue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.repository.GeoServiceRepository;

@PostgresIntegrationTest
@AutoConfigureMockMvc
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GeoServiceProxyControllerIntegrationTest {
  private final String begroeidterreindeelUrl =
      "/app/default/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/proxy/wms";

  private final String begroeidterreindeelLegendUrl =
      "/app/secured/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/proxy/legend";

  private final String pdokWmsProvinciegebiedLegendUrl =
      "/app/secured/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Provinciegebied/proxy/legend";

  private final String obkUrl = "/app/secured/layer/lyr:openbasiskaart-proxied:osm/proxy/wmts";

  private final String pdokWmsGemeentegebiedUrl =
      "/app/default/layer/lyr:pdok-kadaster-bestuurlijkegebieden:Gemeentegebied/proxy/wms";

  private final String pdok3dBasisvoorzieningGebouwenUrl =
      "/app/3d_utrecht/layer/lyr:3d_basisvoorziening_gebouwen_proxy:tiles3d/proxy/tiles3d";

  @Autowired
  private WebApplicationContext context;

  @Autowired
  private GeoServiceRepository geoServiceRepository;

  private MockMvc mockMvc;

  private static final String expectedImagesPath = Objects.requireNonNull(
          GeoServiceProxyControllerIntegrationTest.class.getResource("./"))
      .getPath();

  @BeforeAll
  void initialize() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @Test
  void proxied_legend_from_capabilities_unauthorized() throws Exception {
    final String path = apiBasePath + begroeidterreindeelLegendUrl;
    mockMvc.perform(get(path).param("SCALE", "693745.6953993673").with(setServletPath(path)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @WithMockUser(username = "user")
  void proxied_legend_from_capabilities(TestInfo testInfo) throws Exception {
    final String path = apiBasePath + begroeidterreindeelLegendUrl;
    MvcResult result = mockMvc.perform(get(path)
            .param("SCALE", "693745.6953993673")
            .with(setServletPath(path))
            .accept(MediaType.IMAGE_PNG))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
        .andExpect(header().string("Content-Disposition", "inline; filename=geoserver-GetLegendGraphic.image"))
        .andReturn();
    assertImagesEqual(expectedImagesPath + "begroeidterreindeelLegend_expected.png", result, testInfo);
  }

  @Issue("https://b3partners.atlassian.net/browse/HTM-1451")
  @Test
  @WithMockUser(username = "user")
  void proxied_legend_from_capabilities2(TestInfo testInfo) throws Exception {
    final String path = apiBasePath + pdokWmsProvinciegebiedLegendUrl;
    MvcResult result = mockMvc.perform(get(path).with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
        .andExpect(header().string("Content-Length", new StringIsNotZeroMatcher()))
        .andReturn();

    assertImagesEqual(expectedImagesPath + "pdokWmsProvinciegebiedLegend_expected.png", result, testInfo);
  }

  @SuppressModernizer
  private static void assertImagesEqual(String expectedImageFileName, MvcResult result, TestInfo testInfo)
      throws Exception {
    BufferedImage expectedImage = ImageComparisonUtil.readImageFromResources(expectedImageFileName);

    BufferedImage actualImage =
        ImageIO.read(new ByteArrayInputStream(result.getResponse().getContentAsByteArray()));
    ImageIO.write(actualImage, "png", new File("./target/" + testInfo.getDisplayName() + "_actual.png"));

    ImageComparisonResult imageComparisonResult = new ImageComparison(expectedImage, actualImage)
        .setAllowingPercentOfDifferentPixels(5)
        .setDestination(new File("./target/" + testInfo.getDisplayName() + "_comparison.png"))
        .compareImages();

    assertEquals(ImageComparisonState.MATCH, imageComparisonResult.getImageComparisonState());
  }

  @Test
  void app_not_found_404() throws Exception {
    final String path = apiBasePath + "/app/1234/layer/76/proxy/wms";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Not Found"));
  }

  @Test
  void deny_non_proxied_service() throws Exception {
    final String path = apiBasePath + "/app/default/layer/lyr:snapshot-geoserver:BGT/proxy/wms";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.message").value("Proxy not enabled for requested service"));
  }

  @Test
  void deny_wrong_protocol() throws Exception {
    final String path = apiBasePath
        + "/app/default/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/proxy/wmts";
    mockMvc.perform(get(path).accept(MediaType.APPLICATION_JSON).with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid proxy protocol: wmts"));
  }

  @Test
  void allow_http_post() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path).param("REQUEST", "GetCapabilities").with(setServletPath(path)))
        .andExpect(status().isOk());
  }

  @Test
  void large_http_post() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("VERSION", "1.3.0")
            .param("FORMAT", "image/png")
            .param("STYLES", "")
            .param("TRANSPARENT", "TRUE")
            .param("LAYERS", "postgis:begroeidterreindeel")
            .param("WIDTH", "2775")
            .param("HEIGHT", "1002")
            .param("CRS", "EPSG:28992")
            .param("BBOX", "130574.85495843932,457818.25613033347,133951.6192003861,459037.5418133715")
            .param("CQL_FILTER", StaticTestData.get("large_cql_filter"))
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isOk());
  }

  @Test
  void disallow_invalid_layer_name_param() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("LAYERS", "postgis:invalid_layer_name")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Requested layer name does not match expected layer"));
  }

  @Test
  void disallow_two_layer_names_param() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("LAYERS", "postgis:invalid_layer_name,postgis:begroeidterreindeel")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Multiple layers in LAYERS parameter not supported"));
  }

  @Test
  void disallow_two_layers_param() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("LAYERS", "postgis:begroeidterreindeel")
            .param("LAYERS", "postgis:invalid_layer_name")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Multiple layers in LAYERS parameter not supported"));
  }

  @Test
  void disallow_comma_separated_layer_names_matching_pattern_param() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param(
                "LAYERS",
                "vw_t_gi_postgis:begroeidterreindeel_70cae9814c6144808f1c9bb921099794,other_layer")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Multiple layers in LAYERS parameter not supported"));
  }

  @Test
  void allow_valid_layer_name_pattern_param() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(post(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("LAYERS", "vw_t_gi_postgis:begroeidterreindeel_70cae9814c6144808f1c9bb921099794")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .with(setServletPath(path)))
        .andExpect(status().isOk());
  }

  @Test
  void allow_http_get() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(get(path).param("REQUEST", "GetCapabilities").with(setServletPath(path)))
        .andExpect(status().isOk());
  }

  @Test
  void pdok_wms_get_capabilities() throws Exception {
    final String path = apiBasePath + pdokWmsGemeentegebiedUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetCapabilities")
            .param("SERVICE", "WMS")
            .with(setServletPath(path))
            .header("User-Agent", "Pietje"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_XML))
        .andExpect(
            content().string(startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<WMS_Capabilities")));
  }

  @Test
  void pdok_wms_get_map() throws Exception {
    final String path = apiBasePath + pdokWmsGemeentegebiedUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetMap")
            .param("VERSION", "1.1.1")
            .param("FORMAT", "image/png")
            .param("TRANSPARENT", "TRUE")
            .param("LAYERS", "Gemeentegebied")
            .param("SRS", "EPSG:28992")
            .param("STYLES", "")
            .param("WIDTH", "1431")
            .param("HEIGHT", "1152")
            .param("BBOX", "5864.898958858859,340575.3140154673,283834.9241914773,564349.9255234873")
            .param("SERVICE", "WMS")
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
        .andExpect(header().string("Content-Length", new StringIsNotZeroMatcher()));
  }

  @Test
  @Issue("https://b3partners.atlassian.net/browse/HTM-2437")
  void pdok_wms_get_feature_info_denied_for_layer_with_feature_type() throws Exception {
    // The viewer uses the features API for a layer with a feature type, a GetFeatureInfo through the proxy would
    // return all attributes
    final String path = apiBasePath + pdokWmsGemeentegebiedUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetFeatureInfo")
            .param("SERVICE", "WMS")
            .param("VERSION", "1.3.0")
            .param("LAYERS", "Gemeentegebied")
            .param("QUERY_LAYERS", "Gemeentegebied")
            .param("INFO_FORMAT", "application/json")
            .param("WIDTH", "256")
            .param("HEIGHT", "256")
            .param("I", "128")
            .param("J", "128")
            .param("CRS", "EPSG:28992")
            .param("BBOX", "130574.85495843932,457818.25613033347,133951.6192003861,459037.5418133715")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message")
            .value("GetFeatureInfo not allowed for proxied layer with a feature type"));
  }

  @Test
  void pdok_wms_get_legend_graphic() throws Exception {
    final String path = apiBasePath + pdokWmsGemeentegebiedUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetLegendGraphic")
            .param("VERSION", "1.1.1")
            .param("FORMAT", "image/png")
            .param("LAYER", "Gemeentegebied")
            .param("STYLE", "Gemeentegebied")
            .param("SCALE", "693745.6953993673")
            .param("SERVICE", "WMS")
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
        .andExpect(header().string("Content-Length", new StringIsNotZeroMatcher()));
  }

  @Test
  void wms_secured_proxy_not_in_public_app() throws Exception {
    final String path = apiBasePath + "/app/default/layer/lyr:openbasiskaart-proxied:osm/proxy/wmts";
    mockMvc.perform(get(path)
            .param("REQUEST", "GetCapabilities")
            .param("VERSION", "1.1.1")
            .with(setServletPath(path)))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Forbidden"));

    final String path2 = apiBasePath + layerProxiedWithAuthInPublicApp + "/proxy/wms";
    mockMvc.perform(get(path2)
            .param("REQUEST", "GetCapabilities")
            .param("VERSION", "1.1.0")
            .with(setServletPath(path2)))
        .andExpect(status().isForbidden());
  }

  private ResultActions performLoggedInRequiredAppLayerProxyRequest() throws Exception {
    final String path =
        apiBasePath + "/app/secured/layer/lyr:snapshot-geoserver-proxied:postgis:begroeidterreindeel/proxy/wms";
    return mockMvc.perform(get(path)
        .param("REQUEST", "GetCapabilities")
        .param("VERSION", "1.1.1")
        .with(setServletPath(path)));
  }

  @Test
  void wms_secured_app_denied() throws Exception {
    performLoggedInRequiredAppLayerProxyRequest()
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(401))
        .andExpect(jsonPath("$.url").value("/login"));
  }

  @Test
  @WithMockUser(username = "user")
  void wms_secured_app_granted() throws Exception {
    performLoggedInRequiredAppLayerProxyRequest()
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/vnd.ogc.wms_xml"))
        .andExpect(content().string(containsString("<WMT_MS_Capabilities version=\"1.1.1\"")));
  }

  @Test
  @WithMockUser(username = "user")
  void obk_wmts_get_capabilities() throws Exception {
    final String path = apiBasePath + obkUrl;
    mockMvc.perform(get(path)
            .param("SERVICE", "WMTS")
            .param("REQUEST", "GetCapabilities")
            .param("VERSION", "1.0.0")
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
        .andExpect(content().string(containsString("<TileMatrix")));
  }

  @Test
  @WithMockUser(username = "user")
  void obk_wmts_get_tile() throws Exception {
    final String path = apiBasePath + obkUrl;
    mockMvc.perform(get(path)
            .param("SERVICE", "WMTS")
            .param("VERSION", "1.0.0")
            .param("REQUEST", "GetTile")
            .param("LAYER", "osm")
            .param("STYLE", "default")
            .param("FORMAT", "image/png")
            .param("TILEMATRIXSET", "rd")
            .param("TILEMATRIX", "4")
            .param("TILEROW", "7")
            .param("TILECOL", "8")
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
        .andExpect(header().string("Content-Length", new StringIsNotZeroMatcher()))
        .andExpect(header().exists("Last-Modified"));
  }

  @Test
  @WithMockUser(username = "user")
  void obk_wmts_get_tile_hidpi_substitute_layer() throws Exception {
    // As requested by the viewer on a hi-DPI screen, for a layer with hiDpiSubstituteLayer "osm-hq"
    final String path = apiBasePath + obkUrl;
    mockMvc.perform(get(path)
            .param("layer", "osm-hq")
            .param("style", "default")
            .param("tilematrixset", "rd-hq")
            .param("Service", "WMTS")
            .param("Request", "GetTile")
            .param("Version", "1.0.0")
            .param("Format", "image/png")
            .param("TileMatrix", "5")
            .param("TileCol", "10")
            .param("TileRow", "16")
            .with(setServletPath(path)))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG));
  }

  @Test
  @WithMockUser(username = "user")
  void wmts_get_tile_other_layer_denied() throws Exception {
    final String path = apiBasePath + obkUrl;
    mockMvc.perform(get(path)
            .param("SERVICE", "WMTS")
            .param("VERSION", "1.0.0")
            .param("REQUEST", "GetTile")
            .param("layer", "lufo")
            .param("STYLE", "default")
            .param("FORMAT", "image/png")
            .param("TILEMATRIXSET", "rd")
            .param("TILEMATRIX", "4")
            .param("TILEROW", "7")
            .param("TILECOL", "8")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Requested layer name does not match expected layer"));
  }

  @Test
  void wms_get_map_without_layers_denied() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("VERSION", "1.3.0")
            .param("FORMAT", "image/png")
            .param("WIDTH", "256")
            .param("HEIGHT", "256")
            .param("CRS", "EPSG:28992")
            .param("BBOX", "130574.85495843932,457818.25613033347,133951.6192003861,459037.5418133715")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Missing LAYERS parameter"));
  }

  @Test
  @Issue("https://b3partners.atlassian.net/browse/HTM-2437")
  void wms_cql_filter_query_single_denied() throws Exception {
    // GeoServer's querySingle() can read other layers with the credentials of the service
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("VERSION", "1.3.0")
            .param("FORMAT", "image/png")
            .param("LAYERS", "postgis:begroeidterreindeel")
            .param("STYLES", "")
            .param("WIDTH", "256")
            .param("HEIGHT", "256")
            .param("CRS", "EPSG:28992")
            .param("BBOX", "130574.85495843932,457818.25613033347,133951.6192003861,459037.5418133715")
            .param("CQL_FILTER", "querySingle('postgis:other_layer', 'secret', 'INCLUDE') = 'x'")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("CQL_FILTER parameter is invalid"));
  }

  @Test
  void wms_get_feature_info_other_query_layer_denied() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetFeatureInfo")
            .param("SERVICE", "WMS")
            .param("VERSION", "1.3.0")
            .param("LAYERS", "postgis:begroeidterreindeel")
            .param("QUERY_LAYERS", "postgis:invalid_layer_name")
            .param("INFO_FORMAT", "application/json")
            .param("WIDTH", "256")
            .param("HEIGHT", "256")
            .param("I", "128")
            .param("J", "128")
            .param("CRS", "EPSG:28992")
            .param("BBOX", "130574.85495843932,457818.25613033347,133951.6192003861,459037.5418133715")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Requested layer name does not match expected layer"));
  }

  @Test
  void wms_sld_body_denied() throws Exception {
    final String path = apiBasePath + begroeidterreindeelUrl;
    mockMvc.perform(get(path)
            .param("REQUEST", "GetMap")
            .param("SERVICE", "WMS")
            .param("LAYERS", "postgis:begroeidterreindeel")
            .param("SLD_BODY", "<StyledLayerDescriptor/>")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("SLD_BODY parameter not allowed for proxied services"));
  }

  @Test
  @WithMockUser(username = "user")
  void proxied_legend_layer_override_denied() throws Exception {
    final String path = apiBasePath + begroeidterreindeelLegendUrl;
    mockMvc.perform(get(path)
            .param("SCALE", "693745.6953993673")
            .param("LAYER", "postgis:invalid_layer_name")
            .with(setServletPath(path)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("LAYER parameter not allowed for proxied legend"));
  }

  @Test
  @WithMockUser(username = "user")
  void proxied_legend_with_viewer_and_unknown_params() throws Exception {
    // Parameters the viewer adds are passed on, other parameters (such as MAP) are ignored instead of denied
    final String path = apiBasePath + begroeidterreindeelLegendUrl;
    mockMvc.perform(get(path)
            .param("SCALE", "693745.6953993673")
            .param("LANGUAGE", "nl")
            .param("LEGEND_OPTIONS", "fontAntiAliasing:true;dpi:180")
            .param("MAP", "/maps/secret.map")
            .param("CACHE", "1764255600000")
            .with(setServletPath(path))
            .accept(MediaType.IMAGE_PNG))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG));
  }

  @Test
  @WithMockUser(username = "user")
  void obk_wmts_get_tile_conditional() throws Exception {
    final String path = apiBasePath + obkUrl;

    final DateTimeFormatter httpDateHeaderFormatter = DateTimeFormatter.ofPattern(
            "EEE, dd MMM yyyy HH:mm:ss z", Locale.ENGLISH)
        .withZone(ZoneId.of("GMT"));
    mockMvc.perform(get(path)
            .param("SERVICE", "WMTS")
            .param("VERSION", "1.0.0")
            .param("REQUEST", "GetTile")
            .param("LAYER", "osm")
            .param("STYLE", "default")
            .param("FORMAT", "image/png")
            .param("TILEMATRIXSET", "rd")
            .param("TILEMATRIX", "4")
            .param("TILEROW", "7")
            .param("TILECOL", "8")
            .with(setServletPath(path))
            .header("If-Modified-Since", httpDateHeaderFormatter.format(Instant.now())))
        .andExpect(status().isNotModified());
  }

  @Test
  @WithMockUser(username = "user")
  void get_3d_tiles_proxy() throws Exception {
    final String path = apiBasePath
        + pdok3dBasisvoorzieningGebouwenUrl
        + "/"
        + GeoServiceProxyController.TILES3D_DESCRIPTION_PATH;
    mockMvc.perform(get(path).with(setServletPath(path))).andExpect(status().isOk());
  }

  @Test
  @WithMockUser(username = "user")
  void get_3d_tiles_proxy_tile() throws Exception {
    final String path = apiBasePath + pdok3dBasisvoorzieningGebouwenUrl + "/tileset-5-448-512.json";
    mockMvc.perform(get(path).with(setServletPath(path))).andExpect(status().isOk());
  }

  @Test
  @WithMockUser(username = "user")
  void get_3d_tiles_proxy_no_path() throws Exception {
    final String path = apiBasePath + pdok3dBasisvoorzieningGebouwenUrl;
    mockMvc.perform(get(path).with(setServletPath(path))).andExpect(status().isBadRequest());
  }

  @Test
  @WithMockUser(username = "user")
  void get_3d_tiles_proxy_auth() throws Exception {
    final String path = apiBasePath
        + "/app/3d_utrecht/layer/lyr:3d_utrecht_proxied_auth:tiles3d/proxy/tiles3d"
        + "/"
        + GeoServiceProxyController.TILES3D_DESCRIPTION_PATH;
    mockMvc.perform(get(path).with(setServletPath(path))).andExpect(status().isOk());
  }

  @Test
  void get_3d_tiles_proxy_no_user() throws Exception {
    final String path = apiBasePath
        + "/app/3d_utrecht/layer/lyr:3d_utrecht_proxied_auth:tiles3d/proxy/tiles3d"
        + "/"
        + GeoServiceProxyController.TILES3D_DESCRIPTION_PATH;
    mockMvc.perform(get(path).with(setServletPath(path))).andExpect(status().isUnauthorized());
  }

  @Test
  @WithMockUser(username = "user")
  @Transactional
  void get_3d_tiles_proxy_bad_password() throws Exception {
    GeoService geoService =
        geoServiceRepository.findById("3d_utrecht_proxied_auth").orElseThrow();
    String originalPassword = geoService.getAuthentication().getPassword();
    geoService.getAuthentication().setPassword("wrong_password");
    final String path = apiBasePath
        + "/app/3d_utrecht/layer/lyr:3d_utrecht_proxied_auth:tiles3d/proxy/tiles3d"
        + "/"
        + GeoServiceProxyController.TILES3D_DESCRIPTION_PATH;
    try {
      // An upstream 401 must not be passed on, it would look like the user is not logged in to Tailormap
      mockMvc.perform(get(path).with(setServletPath(path)))
          .andExpect(status().isBadGateway())
          .andExpect(jsonPath("$.code").value(502))
          .andExpect(
              jsonPath("$.message")
                  .value(
                      "Proxied service 3d_utrecht_proxied_auth did not accept the configured credentials"));
    } finally {
      geoService.getAuthentication().setPassword(originalPassword);
    }
  }

  private static class StringIsNotZeroMatcher extends TypeSafeMatcher<String> {
    @Override
    protected boolean matchesSafely(String item) {
      return Long.parseLong(item) > 0;
    }

    @Override
    public void describeTo(Description description) {
      description.appendText("is not zero");
    }
  }
}
