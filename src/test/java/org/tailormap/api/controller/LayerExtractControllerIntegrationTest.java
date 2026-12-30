/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller;

import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestRequestProcessor.setServletPath;
import static org.tailormap.api.controller.LayerExtractController.ExtractOutputFormat.CSV;
import static org.tailormap.api.controller.LayerExtractController.ExtractOutputFormat.GEOJSON;
import static org.tailormap.api.controller.LayerExtractController.ExtractOutputFormat.GEOPACKAGE;
import static org.tailormap.api.controller.LayerExtractController.ExtractOutputFormat.SHAPE;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelPostgis;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelWfs11;
import static org.tailormap.api.controller.TestUrls.layerBegroeidTerreindeelWfs20;
import static org.tailormap.api.controller.TestUrls.layerOsmPolygonPostgis;
import static org.tailormap.api.controller.TestUrls.layerProxiedWithAuthInPublicApp;
import static org.tailormap.api.controller.TestUrls.layerWegdeelSqlServer;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.Issue;
import org.junitpioneer.jupiter.Stopwatch;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.tailormap.api.StaticTestData;
import org.tailormap.api.annotation.PostgresIntegrationTest;

@PostgresIntegrationTest
@AutoConfigureMockMvc
@Execution(ExecutionMode.CONCURRENT)
@Stopwatch
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LayerExtractControllerIntegrationTest extends SseParsingUtils {
  private static final String extractPath = "/extract/";
  private static final String downloadPath = "/extract/download/";
  // Use a unique clientId per test instance to avoid cross-test interference
  // when running concurrently.
  private final String sseClientId = "testcase-" + UUID.randomUUID();

  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  /** SSE connection result; its response buffer accumulates server-sent events. */
  private MvcResult sseResult;

  @BeforeEach
  void start_sse_stream() throws Exception {
    final String sseUrl = apiBasePath + "/events/" + sseClientId;
    sseResult = mockMvc.perform(get(sseUrl)
            .accept(MediaType.TEXT_EVENT_STREAM)
            .with(setServletPath(sseUrl))
            .acceptCharset(StandardCharsets.UTF_8))
        .andExpect(request().asyncStarted())
        .andReturn();
  }

  @Test
  void should_export_large_filter_to_csv() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", CSV.getValue())
            .param("filter", StaticTestData.get("large_cql_filter"))
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(45, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(CSV.getExtension()));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("text/csv"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    final String csvContent = download.getResponse().getContentAsString();
    assertEquals(
        19,
        csvContent.lines().count(),
        "Expected 19 lines in the CSV output, including header and 18 data rows");
  }

  @Test
  void should_export_large_output_to_csv() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "identificatie, class")
            .param("outputFormat", CSV.getValue())
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(5, MINUTES).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(CSV.getExtension()));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("text/csv"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    final String csvContent = download.getResponse().getContentAsString();
    assertEquals(
        3663,
        csvContent.lines().count(),
        "Expected 3663 lines in the CSV output, including header and 3662 data rows");
    csvContent.lines().findFirst().ifPresent(header -> {
      assertThat(header, containsString("identificatie"));
      assertThat(header, containsString("class"));
      // geometry is always included and the name is fixed
      assertThat(header, containsString("the_geom_wkt"));
      // these - among others - should not be exported
      assertThat(header, not(containsString("bronhouder")));
      assertThat(header, not(containsString("lv_publicatiedatum")));
    });
  }

  @Test
  void invalid_filter_should_return_bad_request_on_extract_request() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", "csv")
            .param("filter", "this does not parse")
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isBadRequest())
        .andExpect(result -> assertThat(
            result.getResponse().getContentAsString(), containsString("Could not parse requested filter")));
  }

  /** Sorting on a hidden attribute (terminationdate), a non-existent attribute or the geometry is not allowed. */
  @ParameterizedTest
  @ValueSource(strings = {"terminationdate", "does_not_exist", "geom"})
  void invalid_sort_by_should_return_bad_request_on_extract_request(String sortBy) throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", "csv")
            .param("sortBy", sortBy)
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isBadRequest())
        .andExpect(result -> assertThat(
            result.getResponse().getContentAsString(),
            containsString("Requested sortBy attribute is not available")));
  }

  /**
   * A filter must not use hidden attributes, otherwise their values can be found by filtering (HTM-2413). Hidden in
   * the feature type settings (terminationdate), in the app layer settings (begroeidterreindeeloptalud) or not an
   * attribute of the feature type.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {"terminationdate is null", "begroeidterreindeeloptalud = true", "does_not_exist IN ('1000')"})
  void hidden_or_unknown_attribute_in_filter_should_return_bad_request_on_extract_request(String filter)
      throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", "csv")
            .param("filter", filter)
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isBadRequest())
        .andExpect(result -> assertThat(
            result.getResponse().getContentAsString(),
            containsString("Filter uses an unavailable attribute")));
  }

  /**
   * Without the attributes parameter, attributes hidden in the app layer settings must not be exported, also when the
   * feature type itself has no hidden attributes (HTM-2439). The wegdeel feature type has no hidden attributes, the
   * app layer hides eindregistratie. GeoPackage writes the features as read, so before the fix it contained all
   * attributes. Single file formats (CSV, XLSX, GeoJSON) failed instead, see
   * {@link #should_export_csv_without_attributes_for_feature_type_without_hidden_attributes()}.
   */
  @Test
  void should_not_export_attributes_hidden_in_app_layer_settings() throws Exception {
    byte[] geopackageBytes =
        extract(layerWegdeelSqlServer, GEOPACKAGE, "identificatie = 'G0344.9cbe9a54d127406087e76c102c6ddc45'");
    Path tempFile = Files.createTempFile("tm-extract-", ".gpkg");
    try {
      Files.write(tempFile, geopackageBytes);
      Set<String> columns = new HashSet<>();
      try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + tempFile);
          PreparedStatement statement = connection.prepareStatement("PRAGMA table_info(wegdeel)");
          ResultSet resultSet = statement.executeQuery()) {
        while (resultSet.next()) {
          columns.add(resultSet.getString("name"));
        }
      }
      assertTrue(columns.contains("identificatie"), "Expected identificatie column, columns: " + columns);
      assertTrue(
          columns.contains("tijdstipregistratie"),
          "Expected tijdstipregistratie column, columns: " + columns);
      assertFalse(
          columns.contains("eindregistratie"),
          "Hidden eindregistratie column should not be exported: " + columns);
    } finally {
      Files.deleteIfExists(tempFile);
    }
  }

  /**
   * Without the attributes parameter and a feature type without hidden attributes, single file formats created an
   * output schema without attributes and the extract failed (HTM-2439).
   */
  @Test
  void should_export_csv_without_attributes_for_feature_type_without_hidden_attributes() throws Exception {
    final String header = new String(
            extract(layerOsmPolygonPostgis, CSV, "osm_id = 299933716"), StandardCharsets.UTF_8)
        .lines()
        .findFirst()
        .orElseThrow();
    assertThat(header, containsString("osm_id"));
    assertThat(header, containsString("way_area"));
  }

  /**
   * The name of a WFS feature type has a namespace prefix with a colon, which is not allowed in Windows filenames:
   * the shapefile zip could not be extracted with Windows Explorer (HTM-2485).
   */
  @Issue("https://b3partners.atlassian.net/browse/HTM-2485")
  @Test
  void should_export_wfs_to_shape_with_valid_windows_filenames() throws Exception {
    final byte[] zip = extract(
        layerBegroeidTerreindeelWfs20,
        SHAPE,
        "attributes",
        "identificatie,lv_publicatiedatum,creationdate,tijdstipregistratie,eindregistratie,terminationdate,bronhouder,inonderzoek,relatievehoogteligging,bgt_status,plus_status,plus_fysiekvoorkomen,class,begroeidterreindeeloptalud");

    final Set<String> fileNames = new HashSet<>();
    try (ZipInputStream zipInputStream =
        new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
      ZipEntry entry;
      while ((entry = zipInputStream.getNextEntry()) != null) {
        fileNames.add(entry.getName());
      }
    }

    assertEquals(
        Set.of(
            "postgis_begroeidterreindeelPolygon.cst",
            "postgis_begroeidterreindeelPolygon.dbf",
            "postgis_begroeidterreindeelPolygon.fix",
            "postgis_begroeidterreindeelPolygon.prj",
            "postgis_begroeidterreindeelPolygon.shp",
            "postgis_begroeidterreindeelPolygon.shx"),
        fileNames);
  }

  /** The table name must not have the colon of the WFS feature type name, like the shapefile names (HTM-2485). */
  @Issue("https://b3partners.atlassian.net/browse/HTM-2485")
  @Test
  void should_export_wfs_to_geopackage_with_sanitized_table_name() throws Exception {
    final byte[] geopackageBytes = extract(
        layerBegroeidTerreindeelWfs20, GEOPACKAGE, "identificatie = 'G0344.96db69933eb9484786910579fa11715f'");
    final Path tempFile = Files.createTempFile("tm-extract-", ".gpkg");
    try {
      Files.write(tempFile, geopackageBytes);
      final Set<String> tableNames = new HashSet<>();
      try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + tempFile);
          PreparedStatement contents = connection.prepareStatement("SELECT table_name FROM gpkg_contents");
          ResultSet contentsResult = contents.executeQuery()) {
        while (contentsResult.next()) {
          tableNames.add(contentsResult.getString("table_name"));
        }
        assertEquals(Set.of("postgis_begroeidterreindeel"), tableNames);

        try (PreparedStatement count =
                connection.prepareStatement("SELECT COUNT(*) FROM postgis_begroeidterreindeel");
            ResultSet countResult = count.executeQuery()) {
          assertTrue(countResult.next(), "Expected COUNT(*) query to return a row"); // NOPMD
          assertEquals(1, countResult.getInt(1));
        }
      }
    } finally {
      Files.deleteIfExists(tempFile);
    }
  }

  /** Extract without the attributes parameter and return the downloaded file. */
  private byte[] extract(String appLayerUrl, LayerExtractController.ExtractOutputFormat outputFormat, String filter)
      throws Exception {
    return extract(appLayerUrl, outputFormat, "filter", filter);
  }

  /** Extract with a single extra request parameter and return the downloaded file. */
  private byte[] extract(
      String appLayerUrl,
      LayerExtractController.ExtractOutputFormat outputFormat,
      String paramName,
      String paramValue)
      throws Exception {
    final String extractUrl = apiBasePath + appLayerUrl + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("outputFormat", outputFormat.getValue())
            .param(paramName, paramValue)
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    Awaitility.await().pollInterval(1, SECONDS).atMost(45, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(stream, not(containsString("extract-failed")));
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String extractedDownloadId =
        getDownloadId(getLastCompletedEventJson(sseResult.getResponse().getContentAsString()));
    final String downloadUrl = apiBasePath + appLayerUrl + downloadPath + extractedDownloadId;
    return mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsByteArray();
  }

  /**
   * The GML 3.1.1 parser GeoTools uses for WFS 1.1.0 can't read circular arcs and throws an
   * UnsupportedOperationException, check that the extract fails with an error event.
   */
  @Test
  void curved_geometry_with_wfs_1_1_0_should_fail_on_extract() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelWfs11 + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", "csv")
            // A feature with circular arcs in its geometry
            .param("filter", "identificatie = 'G0344.96db69933eb9484786910579fa11715f'")
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    Awaitility.await().atMost(30, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(stream, containsString("An error occurred during extract creation"));
      assertThat(stream, containsString("Curve segment ArcString is not supported"));
    });
  }

  @WithMockUser(
      username = "tm-admin",
      authorities = {"admin"})
  @Test
  void should_export_wfs_to_csv_with_authentication() throws Exception {
    final String extractUrl = apiBasePath + layerProxiedWithAuthInPublicApp + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "geom,naam,code")
            .param("outputFormat", CSV.getValue())
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(5, MINUTES).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(CSV.getExtension()));

    final String downloadUrl = apiBasePath + layerProxiedWithAuthInPublicApp + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("text/csv"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    final String csvContent = download.getResponse().getContentAsString();
    assertEquals(
        13,
        csvContent.lines().count(),
        "Expected 13 lines in the CSV output, including header and 12 data rows");
    csvContent.lines().findFirst().ifPresent(header -> {
      // geometry is always included and the name is fixed/hardcoded
      assertThat(header, containsString("the_geom_wkt"));
      assertThat(header, containsString("naam"));
      assertThat(header, containsString("code"));
      assertThat(header, startsWith("\"the_geom_wkt\",\"naam\",\"code\""));
      assertThat(header, not(containsString("ligtInLandNaam")));
    });
  }

  @Test
  void should_export_large_filter_to_excel() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", "xlsx")
            .param("filter", StaticTestData.get("large_cql_filter"))
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(30, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, containsString(".xlsx"));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(
              contentType,
              containsString("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    // open the Excel file and check that we have the expected content
    try (InputStream inp = new ByteArrayInputStream(download.getResponse().getContentAsByteArray());
        Workbook wb = WorkbookFactory.create(inp)) {
      Sheet sheet = wb.getSheetAt(0);

      assertEquals(
          18 + /*header row*/ 1,
          sheet.getPhysicalNumberOfRows(),
          () -> "Expected " + 18 + /*header row*/ 1
              + " rows in the Excel sheet, including header and 18 data rows");

      assertAll(
          "Check header and first data row",
          () -> assertEquals(
              "begroeidterreindeel",
              sheet.getSheetName(),
              "Expected sheet name to be begroeidterreindeel"),
          () -> assertEquals(
              14, sheet.getRow(0).getPhysicalNumberOfCells(), "Expected 14 columns in the header row"));

      // Find columns by header name, the columns are in the configured attribute order
      Map<String, Integer> columns = new HashMap<>();
      sheet.getRow(0).forEach(cell -> columns.put(cell.getStringCellValue(), cell.getColumnIndex()));
      assertAll(
          "Check first data row",
          () -> assertEquals(
              CellType.NUMERIC,
              sheet.getRow(1).getCell(columns.get("creationdate")).getCellType(),
              "Expected creationdate cell to be numeric (with date format)"),
          () -> assertEquals(
              "geenWaarde",
              sheet.getRow(1).getCell(columns.get("plus_status")).getStringCellValue()),
          () -> assertEquals(
              "G0344",
              sheet.getRow(1).getCell(columns.get("bronhouder")).getStringCellValue()));
    }
  }

  @Test
  void should_export_large_filter_to_geojson() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", GEOJSON.getValue())
            .param("filter", StaticTestData.get("large_cql_filter"))
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(30, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(GEOJSON.getExtension()));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("application/geo+json"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andExpect(jsonPath("$.type").value("FeatureCollection"))
        .andExpect(jsonPath("$.features.length()").value(18))
        .andExpect(jsonPath("$.features[0].type").value("Feature"))
        .andExpect(jsonPath("$.features[0].geometry").isNotEmpty())
        .andExpect(jsonPath("$.features[0].properties.length()").value(13))
        .andExpect(jsonPath("$.features[0].properties.bronhouder").value("G0344"))
        .andExpect(jsonPath("$.features[0].geometry.type").value("Polygon"))
        // no CRS members
        .andExpect(jsonPath("$.crs").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.features[0].crs").doesNotHaveJsonPath());
  }

  @Test
  void should_export_large_filter_to_shape() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", SHAPE.getValue())
            .param("filter", StaticTestData.get("large_cql_filter"))
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(30, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(SHAPE.getExtension()));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("application/zip"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    // open the downloaded zip file and check that we have the expected content:
    // 6 files with name "begroeidterreindeelPolygon" and 6 different extensions
    try (InputStream inp = new ByteArrayInputStream(download.getResponse().getContentAsByteArray());
        ZipInputStream zipInputStream = new ZipInputStream(inp, StandardCharsets.UTF_8)) {
      Set<String> fileNames = new HashSet<>();
      Set<String> extensions = new HashSet<>();

      ZipEntry entry;
      while ((entry = zipInputStream.getNextEntry()) != null) {
        if (entry.isDirectory()) {
          continue;
        }

        String entryName = entry.getName();
        String fileName =
            entryName.contains("/") ? entryName.substring(entryName.lastIndexOf('/') + 1) : entryName;
        fileNames.add(fileName);

        int lastDot = fileName.lastIndexOf('.');
        assertThat(lastDot, greaterThanOrEqualTo("begroeidterreindeelPolygon".length()));
        assertThat(fileName, startsWith("begroeidterreindeelPolygon."));
        extensions.add(fileName.substring(lastDot + 1));
      }

      assertEquals(6, fileNames.size(), "Expected 6 files in the shapefile zip");
      assertEquals(6, extensions.size(), "Expected 6 unique file extensions in the shapefile zip");
    }
  }

  @Test
  void should_export_to_geopackage() throws Exception {
    final String extractUrl = apiBasePath + layerBegroeidTerreindeelPostgis + extractPath + sseClientId;
    mockMvc.perform(post(extractUrl)
            .accept(MediaType.APPLICATION_JSON)
            .with(setServletPath(extractUrl))
            .with(csrf())
            .param("attributes", "")
            .param("outputFormat", GEOPACKAGE.getValue())
            .param("filter", StaticTestData.get("large_cql_filter"))
            .acceptCharset(StandardCharsets.UTF_8)
            .characterEncoding(StandardCharsets.UTF_8)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED))
        .andExpect(status().isAccepted());

    // The SseEventBus may dispatch events slightly after the POST returns.
    // Awaitility polls the buffered SSE response until the expected content appears.
    Awaitility.await()
        .atMost(10, SECONDS)
        .untilAsserted(() -> assertThat(
            sseResult.getResponse().getContentAsString(), containsString("Extract task received")));

    Awaitility.await().pollInterval(5, SECONDS).atMost(45, SECONDS).untilAsserted(() -> {
      final String stream = sseResult.getResponse().getContentAsString();
      assertThat(count_completed_messages(stream), greaterThanOrEqualTo(1));
    });

    final String lastCompletedEventJson =
        getLastCompletedEventJson(sseResult.getResponse().getContentAsString());
    assertThat(lastCompletedEventJson.length(), greaterThanOrEqualTo(100));

    final String extractedDownloadId = getDownloadId(lastCompletedEventJson);
    assertThat(extractedDownloadId, endsWith(GEOPACKAGE.getExtension()));

    final String downloadUrl = apiBasePath + layerBegroeidTerreindeelPostgis + downloadPath + extractedDownloadId;
    MvcResult download = mockMvc.perform(get(downloadUrl).with(setServletPath(downloadUrl)))
        .andExpect(status().isOk())
        .andExpect(result -> {
          String contentType = result.getResponse().getContentType();
          assertThat(contentType, containsString("application/geopackage+sqlite3"));

          String contentDisposition = result.getResponse().getHeader("Content-Disposition");
          assertThat(contentDisposition, containsString("attachment; filename="));
          assertThat(contentDisposition, containsString(extractedDownloadId));
        })
        .andReturn();

    byte[] geopackageBytes = download.getResponse().getContentAsByteArray();
    Path tempFile = Files.createTempFile("tm-extract-", ".gpkg");

    try {
      Files.write(tempFile, geopackageBytes);

      try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + tempFile);
          PreparedStatement statement =
              connection.prepareStatement("SELECT COUNT(*) FROM begroeidterreindeel");
          ResultSet resultSet = statement.executeQuery()) {

        assertTrue(
            resultSet.next(), // NOPMD  - we just want to check that it returns a row
            "Expected COUNT(*) query to return a row");
        assertEquals(18, resultSet.getInt(1), "Expected 18 records in begroeidterreindeel table");
      }
    } finally {
      Files.deleteIfExists(tempFile);
    }
  }
}
