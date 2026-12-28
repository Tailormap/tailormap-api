/*
 * Copyright (C) 2021 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.data.rest.core.annotation.RestResource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.security.annotation.PreAuthorizeAdmin;
import tools.jackson.databind.JsonNode;

@PreAuthorizeAdmin
@RepositoryRestResource(path = "configs", collectionResourceRel = "configs", itemResourceRel = "config")
public interface ConfigurationRepository extends JpaRepository<Configuration, String> {
  @RestResource(exported = false)
  @PreAuthorize("permitAll()")
  Optional<Configuration> findByKey(String key);

  @PreAuthorize("permitAll()")
  default String get(String key) {
    return get(key, null);
  }

  @PreAuthorize("permitAll()")
  default String get(String key, String defaultValue) {
    return findByKey(key).map(Configuration::getValue).orElse(defaultValue);
  }

  /**
   * Get the codes of the selected coordinate reference systems, the first one is the default. These are checked
   * against the CRS catalogue when saved, so a selected CRS is always valid.
   */
  @PreAuthorize("permitAll()")
  default List<String> getSelectedCrsCodes() {
    // Don't use findJsonValueByKey(): only admins can call it
    return findByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS)
        .map(Configuration::getJsonValue)
        .map(selected -> selected.valueStream()
            .map(item -> item.path("code").asString(""))
            .toList())
        .orElse(List.of());
  }

  /**
   * Check whether a CRS is one of the selected coordinate reference systems.
   *
   * @param crs the CRS code, must be written exactly as in the selection, e.g. {@code EPSG:28992}
   */
  @PreAuthorize("permitAll()")
  default boolean isSelectedCrs(String crs) {
    return getSelectedCrsCodes().contains(crs);
  }

  @RestResource(exported = false)
  @PreAuthorize("permitAll()")
  @Query("from Configuration c where c.key = :key and c.availableForViewer = true")
  Optional<Configuration> getAvailableForViewer(@Param("key") String key);

  /**
   * Get the stored JSON value. In a {@code @HandleBeforeSave} event handler {@link #findByKey(String)} returns the
   * entity with the changes of the request, because Spring Data REST keeps the persistence context open.
   */
  @RestResource(exported = false)
  @Query("select c.jsonValue from Configuration c where c.key = :key")
  Optional<JsonNode> findJsonValueByKey(@Param("key") String key);

  @RestResource(exported = false)
  void deleteConfigurationByKey(String configKey);
}
