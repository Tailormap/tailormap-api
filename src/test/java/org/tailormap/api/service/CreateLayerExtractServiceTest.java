/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.service;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.rasc.sse.eventbus.SseEvent;
import ch.rasc.sse.eventbus.SseEventBus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.tailormap.api.controller.LayerExtractController.ExtractOutputFormat;
import org.tailormap.api.geotools.featuresources.FeatureSourceFactoryHelper;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.util.UUIDv7;
import tools.jackson.databind.json.JsonMapper;

class CreateLayerExtractServiceTest {
  @TempDir
  private Path tempDir;

  /**
   * The extract is created asynchronously, so any exception must be reported to the client with an SSE event,
   * otherwise the client waits indefinitely for the extract.
   */
  @ParameterizedTest
  @EnumSource(ExtractOutputFormat.class)
  @SuppressWarnings("PMD.DisposeDataStore") // openGeoToolsFeatureSource() is only stubbed, nothing to dispose
  void should_emit_error_for_any_exception(ExtractOutputFormat outputFormat) throws Exception {
    SseEventBus eventBus = mock(SseEventBus.class);
    FeatureSourceFactoryHelper featureSourceFactoryHelper = mock(FeatureSourceFactoryHelper.class);
    when(featureSourceFactoryHelper.openGeoToolsFeatureSource(any(TMFeatureType.class)))
        .thenThrow(new IllegalStateException("Something unexpected went wrong"));

    CreateLayerExtractService service = new CreateLayerExtractService(
        eventBus, JsonMapper.builder().build(), featureSourceFactoryHelper, mock(ZipService.class));
    ReflectionTestUtils.setField(service, "exportFilesBaseLocation", tempDir.toString());
    ReflectionTestUtils.setField(service, "progressReportInterval", 100);
    service.initializeExtractDirectory();

    service.createLayerExtract(
        "test-client",
        new TMFeatureType().setName("test_feature_type"),
        Set.of("naam"),
        null,
        null,
        null,
        outputFormat,
        "test-extract" + outputFormat.getExtension());

    ArgumentCaptor<SseEvent> events = ArgumentCaptor.forClass(SseEvent.class);
    verify(eventBus, atLeast(2)).handleEvent(events.capture());
    List<SseEvent> allEvents = events.getAllValues();
    String lastEventData = String.valueOf(allEvents.getLast().data());
    assertThat(lastEventData, containsString("extract-failed"));
    assertThat(lastEventData, containsString("Something unexpected went wrong"));
  }

  /**
   * The files of a shapefile are written to a working directory before they are zipped. Their names can look like the
   * name of an extract of another client, but the cleanup must not delete them while the extract is being created.
   */
  @Test
  void should_not_delete_files_of_shapefile_extract_in_progress_on_cleanup() throws Exception {
    CreateLayerExtractService service = createServiceForCleanup();
    Path exportRoot = Path.of(service.getExportFilesLocation());
    Path workingDirectory =
        Files.createDirectory(exportRoot.resolve("featuretype_test-client_" + UUIDv7.randomV7()));
    Path shapefile = Files.createFile(workingDirectory.resolve("namespace_feature_typePolygon.shp"));
    Path unattachedExtract =
        Files.createFile(exportRoot.resolve("featuretype_other-client_" + UUIDv7.randomV7() + ".zip"));

    service.cleanupExpiredExtracts();

    assertTrue(Files.exists(shapefile), "File of extract in progress should not be deleted");
    assertFalse(Files.exists(unattachedExtract), "Extract of unknown client should be deleted");
  }

  /** The cleanup splits the filename on underscores and dots to find the client id, so the name can't have those. */
  @ParameterizedTest
  @ValueSource(strings = {"osm_polygon", "namespace:osm_polygon", "osm.polygon"})
  void should_not_delete_extract_of_connected_client_on_cleanup(String featureTypeName) throws Exception {
    CreateLayerExtractService service = createServiceForCleanup();
    String filename = service.createExtractFilename(
        "test-client", new TMFeatureType().setName(featureTypeName), ExtractOutputFormat.SHAPE);
    Path exportRoot = Path.of(service.getExportFilesLocation());
    Path extract = Files.createFile(exportRoot.resolve(filename));
    Path workingDirectory = Files.createDirectory(exportRoot.resolve(filename.replace(".zip", "")));

    service.cleanupExpiredExtracts();

    assertTrue(Files.exists(extract), "Extract of connected client should not be deleted");
    assertTrue(Files.exists(workingDirectory), "Working directory of connected client should not be deleted");
  }

  private CreateLayerExtractService createServiceForCleanup() {
    SseEventBus eventBus = mock(SseEventBus.class);
    when(eventBus.getAllClientIds()).thenReturn(Set.of("test-client"));
    CreateLayerExtractService service = new CreateLayerExtractService(
        eventBus, JsonMapper.builder().build(), mock(FeatureSourceFactoryHelper.class), mock(ZipService.class));
    ReflectionTestUtils.setField(service, "exportFilesBaseLocation", tempDir.toString());
    ReflectionTestUtils.setField(service, "cleanupIntervalMinutes", 120);
    service.initializeExtractDirectory();
    return service;
  }
}
