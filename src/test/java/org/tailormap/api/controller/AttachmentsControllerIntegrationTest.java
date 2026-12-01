/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelPostgis;
import static org.tailormap.api.controller.TestUrls.layerKadastraalPerceel;
import static org.tailormap.api.controller.TestUrls.layerWaterdeelOracle;
import static org.tailormap.api.controller.TestUrls.layerWegdeelSqlServer;
import static org.tailormap.api.persistence.Group.ADMIN;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.Stopwatch;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.tailormap.api.annotation.PostgresIntegrationTest;

@PostgresIntegrationTest
@AutoConfigureMockMvc
@Stopwatch
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Execution(value = ExecutionMode.SAME_THREAD, reason = "we need specific ordering of tests")
class AttachmentsControllerIntegrationTest {

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  @Autowired
  private WebApplicationContext context;

  private MockMvc mockMvc;

  private static final MockMultipartFile attachmentMetadata = new MockMultipartFile(
      "attachmentMetadata", "metadata.json", "application/json", """
{
"attributeName":"bijlage",
"mimeType":"image/svg+xml",
"fileName":"lichtpunt.svg",
"description":"A test SVG attachment"
}
""".getBytes(StandardCharsets.UTF_8));

  private static Stream<Arguments> testUrls() {
    return Stream.of(
        Arguments.of(layerBegroeidTerreindeelPostgis + "/feature/21f95499702e3a5d05230d2ae596ea1c/attachments"),
        Arguments.of(layerWaterdeelOracle + "/feature/93294fda97a19c37080849c5c1fddbf3/attachments"),
        Arguments.of(layerWegdeelSqlServer + "/feature/c9baca2a2f078038ace1b3a1acf8e0c8/attachments"),
        Arguments.of(layerKadastraalPerceel + "/feature/NL.IMKAD.KadastraalObject.26250013470000/attachments"));
  }

  private static Stream<Arguments> getFeaturesTestUrls() {
    return Stream.of(
        arguments(layerBegroeidTerreindeelPostgis, 132255, 458382, 10, "21f95499702e3a5d05230d2ae596ea1c"),
        arguments(layerWaterdeelOracle, 132139, 458390, 10, "93294fda97a19c37080849c5c1fddbf3"),
        arguments(layerWegdeelSqlServer, 130819, 458989, 10, "c9baca2a2f078038ace1b3a1acf8e0c8"),
        arguments(layerKadastraalPerceel, 131361, 459069, 3, "NL.IMKAD.KadastraalObject.26250013470000"));
  }

  private static final String layerNotEditableUrl =
      "/app/default/layer/lyr:snapshot-geoserver:postgis:bak/feature/dbbe3dd9c3e45f1261faf5f74c67e19e/attachments";

  private static final String attachmentsNotSupportedUrl =
      "/app/default/layer/lyr:snapshot-geoserver:postgis:osm_polygon/feature/299933373/attachments";

  @BeforeAll
  void initialize() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @Order(1)
  @ParameterizedTest
  @MethodSource("testUrls")
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  @ValueSource(strings = {layerBegroeidTerreindeelPostgis + "/feature/325f7d92cadf2d523853ef0b561dd9a5/attachments"})
  void add_attachment(String url) throws Exception {
    url = apiBasePath + url;

    byte[] svgBytes = new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray();

    MockMultipartFile svgFile = new MockMultipartFile("attachment", "lichtpunt.svg", "image/svg+xml", svgBytes);

    mockMvc.perform(MockMvcRequestBuilders.multipart(url)
            .file(attachmentMetadata)
            .file(svgFile)
            .with(request -> {
              request.setMethod("POST");
              return request;
            })
            .with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isCreated())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.description").value("A test SVG attachment"))
        .andExpect(jsonPath("$.fileName").value("lichtpunt.svg"))
        .andExpect(jsonPath("$.mimeType").value("image/svg+xml"))
        .andExpect(jsonPath("$.attachmentId").isNotEmpty())
        .andExpect(jsonPath("$.createdAt").isNotEmpty())
        .andExpect(jsonPath("$.createdBy").isNotEmpty())
        .andExpect(jsonPath("$.attachmentSize").value(svgBytes.length));
  }

  @Order(1)
  @ParameterizedTest
  @MethodSource("testUrls")
  void add_attachment_unauthorised(String url) throws Exception {
    url = apiBasePath + url;

    byte[] svgBytes = new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray();

    MockMultipartFile svgFile = new MockMultipartFile("attachment", "lichtpunt.svg", "image/svg+xml", svgBytes);

    mockMvc.perform(MockMvcRequestBuilders.multipart(url)
            .file(attachmentMetadata)
            .file(svgFile)
            .with(request -> {
              request.setMethod("POST");
              return request;
            })
            .with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isUnauthorized());
  }

  private ResultActions addAttachmentWithMetadata(String metadataJson) throws Exception {
    String url =
        apiBasePath + layerBegroeidTerreindeelPostgis + "/feature/21f95499702e3a5d05230d2ae596ea1c/attachments";
    byte[] svgBytes = new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray();
    return mockMvc.perform(MockMvcRequestBuilders.multipart(url)
        .file(new MockMultipartFile(
            "attachmentMetadata",
            "metadata.json",
            "application/json",
            metadataJson.getBytes(StandardCharsets.UTF_8)))
        .file(new MockMultipartFile("attachment", "lichtpunt.svg", "image/svg+xml", svgBytes))
        .with(request -> {
          request.setMethod("POST");
          return request;
        })
        .with(setServletPath(url))
        .accept(MediaType.APPLICATION_JSON));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void add_attachment_without_required_metadata() throws Exception {
    addAttachmentWithMetadata("""
{"attributeName":"bijlage"}
""").andExpect(status().isBadRequest());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void add_attachment_with_invalid_mime_type() throws Exception {
    addAttachmentWithMetadata("""
{"attributeName":"bijlage","mimeType":"not a mime type","fileName":"lichtpunt.png"}
""")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid MIME type \"not a mime type\""));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void add_attachment_with_mismatched_extension_and_mime_type() throws Exception {
    // HTM-2438: a file named "evil.png" that declares an active content type must be rejected even
    // though the ".png" extension matches the accept list.
    addAttachmentWithMetadata("""
{"attributeName":"bijlage","mimeType":"text/html","fileName":"evil.png","description":"x"}
""")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("File type or extension not allowed"));
  }

  @Order(1)
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void add_attachments_not_supported() throws Exception {
    String url = apiBasePath + attachmentsNotSupportedUrl;

    byte[] svgBytes = new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray();

    MockMultipartFile svgFile = new MockMultipartFile("attachment", "lichtpunt.svg", "image/svg+xml", svgBytes);

    mockMvc.perform(MockMvcRequestBuilders.multipart(url)
            .file(attachmentMetadata)
            .file(svgFile)
            .with(request -> {
              request.setMethod("POST");
              return request;
            })
            .with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Layer does not support attachments"));
  }

  @Order(1)
  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void add_attachments_to_non_editable_layer() throws Exception {
    String url = apiBasePath + layerNotEditableUrl;

    byte[] svgBytes = new ClassPathResource("test/lichtpunt.svg").getContentAsByteArray();

    MockMultipartFile svgFile = new MockMultipartFile("attachment", "lichtpunt.svg", "image/svg+xml", svgBytes);

    mockMvc.perform(MockMvcRequestBuilders.multipart(url)
            .file(attachmentMetadata)
            .file(svgFile)
            .with(request -> {
              request.setMethod("POST");
              return request;
            })
            .with(setServletPath(url))
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.message").value("Layer is not editable"));
  }

  @Order(2)
  @ParameterizedTest
  @MethodSource("testUrls")
  void list_attachments(String url) throws Exception {
    url = apiBasePath + url;

    mockMvc.perform(get(url).with(setServletPath(url)).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.[0].description").value("A test SVG attachment"))
        .andExpect(jsonPath("$.[0].fileName").value("lichtpunt.svg"))
        .andExpect(jsonPath("$.[0].mimeType").value("image/svg+xml"))
        .andExpect(jsonPath("$.[0].attachmentId").isNotEmpty())
        .andExpect(jsonPath("$.[0].createdAt").isNotEmpty())
        .andExpect(jsonPath("$.[0].createdBy").isNotEmpty())
        .andExpect(jsonPath("$.[0].attachmentSize").isNotEmpty());
  }

  @Order(2)
  @ParameterizedTest
  @MethodSource("testUrls")
  void get_attachment(String url) throws Exception {
    url = apiBasePath + url;

    // First get the list of attachments to retrieve the attachmentId
    String responseContent = mockMvc.perform(
            get(url).with(setServletPath(url)).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();

    // Extract attachmentId from the response (assuming it's the first attachment)
    String attachmentId = JsonPath.read(responseContent, "$.[0].attachmentId");
    // Now get the actual attachment
    String attachmentUrl = url.substring(0, url.indexOf("/feature")) + "/attachment/" + attachmentId;

    mockMvc.perform(get(attachmentUrl)
            .with(setServletPath(attachmentUrl))
            .accept(MediaType.APPLICATION_OCTET_STREAM))
        .andExpect(status().isOk())
        .andExpect(content().contentType("image/svg+xml"))
        .andExpect(header().string("Content-Type", "image/svg+xml"))
        // HTM-2438: served inline but hardened against active content (e.g. script in the SVG)
        .andExpect(header().string(
                "Content-Disposition",
                ContentDisposition.inline()
                    .filename("lichtpunt.svg", StandardCharsets.UTF_8)
                    .build()
                    .toString()))
        .andExpect(header().string("Content-Security-Policy", "sandbox"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(content()
            .bytes(new ClassPathResource("test/lichtpunt.svg")
                .getInputStream()
                .readAllBytes()));
  }

  @Order(2)
  @ParameterizedTest
  @MethodSource("getFeaturesTestUrls")
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void get_features_with_attachments(String layerUrl, int x, int y, int distance, String expectedGmlId)
      throws Exception {
    String gmlIdKey = "gmlid";
    switch (layerUrl) {
      case TestUrls.layerBegroeidTerreindeelPostgis, TestUrls.layerWegdeelSqlServer -> {}
      case TestUrls.layerWaterdeelOracle -> gmlIdKey = "GMLID";
      case TestUrls.layerKadastraalPerceel -> {
        expectedGmlId = "26250013470000";
        gmlIdKey = "identificatie";
      }
    }
    final String getUrl = apiBasePath + layerUrl + "/features";
    mockMvc.perform(get(getUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(getUrl))
            .param("x", String.valueOf(x))
            .param("y", String.valueOf(y))
            .param("distance", String.valueOf(distance))
            .param("withAttachments", "true"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.features").isArray())
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes").isNotEmpty())
        .andExpect(jsonPath("$.features[0].attributes." + gmlIdKey).value(expectedGmlId))
        .andExpect(jsonPath("$.columnMetadata[?(@.name=='" + gmlIdKey + "')]")
            .isNotEmpty())
        .andExpect(jsonPath("$.attachmentMetadata[0].maxAttachmentSize").value(4_000_000))
        .andExpect(
            jsonPath("$.attachmentMetadata[0].mimeType").value("image/jpeg, image/svg+xml, .png, image/*"))
        .andExpect(jsonPath("$.attachmentMetadata[0].attributeName").value("bijlage"))
        .andExpect(jsonPath("$.features[0].attachments").isArray())
        .andExpect(jsonPath("$.features[0].attachments[0].fileName").value("lichtpunt.svg"));
  }

  @Order(Integer.MAX_VALUE)
  @ParameterizedTest
  @MethodSource("testUrls")
  @WithMockUser(
      username = "tm-admin",
      authorities = {ADMIN})
  void delete_attachment(String url) throws Exception {
    url = apiBasePath + url;

    // First get the list of attachments to retrieve the attachmentId
    String responseContent = mockMvc.perform(
            get(url).with(setServletPath(url)).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();

    // Extract attachmentId from the response (assuming it's the first attachment)
    String attachmentId = JsonPath.read(responseContent, "$.[0].attachmentId");
    // Now get the actual attachment
    String attachmentUrl = url.substring(0, url.indexOf("/feature")) + "/attachment/" + attachmentId;

    mockMvc.perform(delete(attachmentUrl)
            .with(setServletPath(attachmentUrl))
            .accept(MediaType.APPLICATION_OCTET_STREAM))
        .andExpect(status().isNoContent());
  }

  @Order(2)
  @ParameterizedTest
  @MethodSource("testUrls")
  void delete_attachment_unauthorised(String url) throws Exception {
    url = apiBasePath + url;

    // First get the list of attachments to retrieve the attachmentId
    String responseContent = mockMvc.perform(
            get(url).with(setServletPath(url)).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();

    // Extract attachmentId from the response (assuming it's the first attachment)
    String attachmentId = JsonPath.read(responseContent, "$.[0].attachmentId");
    // Now get the actual attachment
    String attachmentUrl = url.substring(0, url.indexOf("/feature")) + "/attachment/" + attachmentId;

    mockMvc.perform(delete(attachmentUrl)
            .with(setServletPath(attachmentUrl))
            .accept(MediaType.APPLICATION_OCTET_STREAM))
        .andExpect(status().isUnauthorized());
  }
}
