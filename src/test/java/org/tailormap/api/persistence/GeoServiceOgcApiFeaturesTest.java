/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tailormap.api.persistence.json.FeatureTypeRef;
import org.tailormap.api.persistence.json.GeoServiceDefaultLayerSettings;
import org.tailormap.api.persistence.json.GeoServiceLayer;
import org.tailormap.api.persistence.json.GeoServiceLayerSettings;
import org.tailormap.api.repository.FeatureSourceRepository;

class GeoServiceOgcApiFeaturesTest {
  private static final long OGC_API_SOURCE_ID = 1L;
  private static final long WFS_SOURCE_ID = 2L;

  private final TMFeatureSource ogcApiSource = new TMFeatureSource()
      .setProtocol(TMFeatureSource.Protocol.OGC_API_FEATURES)
      .setUrl("https://example.com/ogc/v1");
  private final GeoServiceLayer layer = new GeoServiceLayer().name("Gemeentegebied");
  private FeatureSourceRepository featureSourceRepository;
  private GeoService geoService;

  @BeforeEach
  void setUp() {
    featureSourceRepository = mock(FeatureSourceRepository.class);
    when(featureSourceRepository.findById(OGC_API_SOURCE_ID)).thenReturn(Optional.of(ogcApiSource));
    when(featureSourceRepository.findById(WFS_SOURCE_ID))
        .thenReturn(Optional.of(new TMFeatureSource().setProtocol(TMFeatureSource.Protocol.WFS)));
    geoService = new GeoService();
  }

  private void setLayerFeatureType(Long featureSourceId, String featureTypeName) {
    geoService
        .getSettings()
        .putLayerSettingsItem(
            layer.getName(),
            new GeoServiceLayerSettings()
                .featureType(new FeatureTypeRef()
                    .featureSourceId(featureSourceId)
                    .featureTypeName(featureTypeName)));
  }

  @Test
  void should_use_collection_id_from_layer_settings() {
    setLayerFeatureType(OGC_API_SOURCE_ID, "gemeentegebied");

    GeoService.OgcApiFeaturesCollection collection =
        geoService.findOgcApiFeaturesCollectionForLayer(layer, featureSourceRepository);

    assertNotNull(collection);
    assertSame(ogcApiSource, collection.featureSource());
    assertEquals("gemeentegebied", collection.collectionId());
  }

  @Test
  void should_use_layer_name_as_collection_id_by_default() {
    setLayerFeatureType(OGC_API_SOURCE_ID, null);

    GeoService.OgcApiFeaturesCollection collection =
        geoService.findOgcApiFeaturesCollectionForLayer(layer, featureSourceRepository);

    assertNotNull(collection);
    assertEquals("Gemeentegebied", collection.collectionId());
  }

  @Test
  void should_use_default_feature_source_of_service() {
    geoService
        .getSettings()
        .defaultLayerSettings(new GeoServiceDefaultLayerSettings()
            .featureType(new FeatureTypeRef().featureSourceId(OGC_API_SOURCE_ID)));

    GeoService.OgcApiFeaturesCollection collection =
        geoService.findOgcApiFeaturesCollectionForLayer(layer, featureSourceRepository);

    assertNotNull(collection);
    assertSame(ogcApiSource, collection.featureSource());
    assertEquals("Gemeentegebied", collection.collectionId());
  }

  @Test
  void should_return_null_for_wfs_source() {
    setLayerFeatureType(WFS_SOURCE_ID, "gemeentegebied");

    assertNull(geoService.findOgcApiFeaturesCollectionForLayer(layer, featureSourceRepository));
  }

  @Test
  void should_return_null_without_feature_source() {
    assertNull(geoService.findOgcApiFeaturesCollectionForLayer(layer, featureSourceRepository));
  }
}
