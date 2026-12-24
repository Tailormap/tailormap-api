/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.tailormap.api.persistence.helper.TMFeatureTypeHelper.getConfiguredAttributes;
import static org.tailormap.api.persistence.helper.TMFeatureTypeHelper.getNewFeatureGeometryType;
import static org.tailormap.api.persistence.helper.TMFeatureTypeHelper.getVisibleCombinationLists;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.tailormap.api.persistence.TMFeatureType;
import org.tailormap.api.persistence.json.AppLayerSettings;
import org.tailormap.api.persistence.json.AttributeSettings;
import org.tailormap.api.persistence.json.CombinationList;
import org.tailormap.api.persistence.json.FeatureTypeSettings;
import org.tailormap.api.persistence.json.TMAttributeDescriptor;
import org.tailormap.api.persistence.json.TMAttributeType;
import org.tailormap.api.persistence.json.TMGeometryType;

class TMFeatureTypeHelperTest {

  private static TMFeatureType featureType(TMAttributeType geometryType, TMGeometryType newFeatureGeometryType) {
    TMFeatureType ft = new TMFeatureType();
    ft.setAttributes(List.of(new TMAttributeDescriptor().name("geom").type(geometryType)));
    ft.setDefaultGeometryAttribute("geom");
    ft.setSettings(new FeatureTypeSettings().newFeatureGeometryType(newFeatureGeometryType));
    return ft;
  }

  @Test
  void new_feature_geometry_type_for_generic_geometry_attribute() {
    assertEquals(
        TMGeometryType.POLYGON,
        getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, TMGeometryType.POLYGON)));
    assertEquals(
        TMGeometryType.POINT,
        getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, TMGeometryType.POINT)));
  }

  @Test
  void new_feature_geometry_type_not_set() {
    assertNull(getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, null)));
  }

  @Test
  void new_feature_geometry_type_ignored_for_specific_geometry_attribute() {
    assertNull(getNewFeatureGeometryType(featureType(TMAttributeType.LINESTRING, TMGeometryType.POLYGON)));
  }

  @Test
  void new_feature_geometry_type_ignored_for_multi_geometry() {
    assertNull(getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, TMGeometryType.MULTIPOLYGON)));
  }

  @Test
  void new_feature_geometry_type_ignored_when_generic() {
    assertNull(getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, TMGeometryType.GEOMETRY)));
    assertNull(
        getNewFeatureGeometryType(featureType(TMAttributeType.GEOMETRY, TMGeometryType.GEOMETRY_COLLECTION)));
  }

  @Test
  void get_configured_attributes() {
    TMFeatureType ft = new TMFeatureType();
    final Function<String, TMAttributeDescriptor> att =
        (name) -> new TMAttributeDescriptor().name(name).comment("comment for " + name);
    ft.setAttributes(List.of(
        att.apply("a"),
        att.apply("b"),
        att.apply("c"),
        att.apply("d"),
        att.apply("e"),
        att.apply("f"),
        att.apply("m"),
        att.apply("n"),
        att.apply("o"),
        att.apply("q")));

    ft.setSettings(new FeatureTypeSettings()
        .putAttributeSettingsItem("d", new AttributeSettings().title("d title"))
        .addHideAttributesItem("b")
        .addHideAttributesItem("q")
        .addHideAttributesItem("o")
        .addAttributeOrderItem("c")
        .addAttributeOrderItem("d")
        .addAttributeOrderItem("e")
        .addAttributeOrderItem("o")
        .addAttributeOrderItem("a"));

    AppLayerSettings appLayerSettings = new AppLayerSettings();
    appLayerSettings.setHideAttributes(List.of("e", "f"));

    Map<String, TMFeatureTypeHelper.AttributeWithSettings> configuredAttributes =
        getConfiguredAttributes(ft, appLayerSettings);
    // Compare using Lists to explicitly check the ordering
    assertEquals(
        List.of(
            "c",
            "d",
            // "e" and "f" are hidden in app layer settings
            // "o" is hidden in feature type settings
            "a",
            // after ordered attributes, remaining attributes in original feature type order
            "m",
            "n"),
        new ArrayList<>(configuredAttributes.keySet()));

    assertEquals("d title", configuredAttributes.get("d").settings().getTitle());

    assertEquals(
        "comment for m",
        configuredAttributes.get("m").attributeDescriptor().getComment());
  }

  private static final CombinationList GROUP_SPECIES = new CombinationList()
      .attributes(List.of("group", "species"))
      .rows(List.of(
          List.of("Birds", "House sparrow"),
          List.of("Birds", "Blackbird"),
          List.of("Mammals", "Badger"),
          List.of("Mammals", "Hedgehog"),
          List.of("Survey", "Badger")));
  private static final CombinationList GROUP_BEHAVIOUR = new CombinationList()
      .attributes(List.of("group", "behaviour"))
      .rows(List.of(
          List.of("Birds", "Singing"),
          List.of("Birds", "Dead"),
          List.of("Mammals", "Dead"),
          List.of("Mammals", "Tracks")));
  private static final CombinationList GROUP_STAGE = new CombinationList()
      .attributes(List.of("group", "stage"))
      .rows(List.of(List.of("Birds", "Egg"), List.of("Birds", "Adult")));
  private static final CombinationList GROUP_MATERIAL = new CombinationList()
      .attributes(List.of("group", "material"))
      .rows(List.of(List.of("Survey", "Camera"), List.of("Survey", "Trap")));

  private static TMFeatureType observationFeatureType() {
    TMFeatureType ft = new TMFeatureType();
    ft.setAttributes(Stream.of("group", "species", "behaviour", "stage", "material", "remark")
        .map(name -> new TMAttributeDescriptor().name(name))
        .toList());
    ft.setSettings(new FeatureTypeSettings()
        .combinationLists(List.of(GROUP_SPECIES, GROUP_BEHAVIOUR, GROUP_STAGE, GROUP_MATERIAL)));
    return ft;
  }

  @Test
  void visible_combination_lists_all_visible() {
    assertEquals(
        List.of(GROUP_SPECIES, GROUP_BEHAVIOUR, GROUP_STAGE, GROUP_MATERIAL),
        getVisibleCombinationLists(observationFeatureType(), new AppLayerSettings()));
  }

  @Test
  void visible_combination_lists_without_lists_hidden_in_feature_type_or_app_layer() {
    TMFeatureType ft = observationFeatureType();
    ft.getSettings().addHideAttributesItem("stage");
    AppLayerSettings appLayerSettings = new AppLayerSettings().hideAttributes(List.of("material"));
    assertEquals(List.of(GROUP_SPECIES, GROUP_BEHAVIOUR), getVisibleCombinationLists(ft, appLayerSettings));
  }

  @Test
  void visible_combination_lists_without_lists_with_attribute_no_longer_in_feature_type() {
    TMFeatureType ft = observationFeatureType();
    ft.setAttributes(ft.getAttributes().stream()
        .filter(attribute -> !attribute.getName().equals("behaviour"))
        .toList());
    assertEquals(
        List.of(GROUP_SPECIES, GROUP_STAGE, GROUP_MATERIAL),
        getVisibleCombinationLists(ft, new AppLayerSettings()));
  }

  @Test
  void visible_combination_lists_without_combination_lists() {
    TMFeatureType ft = observationFeatureType();
    ft.getSettings().setCombinationLists(null);
    assertTrue(getVisibleCombinationLists(ft, new AppLayerSettings()).isEmpty());
  }
}
