/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.rest.core.annotation.HandleBeforeSave;
import org.springframework.data.rest.core.annotation.RepositoryEventHandler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.TMFeatureSource;
import org.tailormap.api.persistence.json.ServiceAuthentication;

/**
 * Passwords are never returned to the client (see {@link org.tailormap.api.security.ServiceAuthenticationMixin}), so
 * a client can't send the current password back on update. An empty password on update keeps the stored password.
 */
@Component
@RepositoryEventHandler
public class ServiceAuthenticationEventHandler {
  private final JdbcTemplate jdbcTemplate;

  public ServiceAuthenticationEventHandler(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  @HandleBeforeSave
  public void keepGeoServicePassword(GeoService geoService) {
    keepStoredPassword(
        geoService.getAuthentication(),
        "select authentication->>'password' from geo_service where id = ?",
        geoService.getId());
  }

  @HandleBeforeSave
  public void keepFeatureSourcePassword(TMFeatureSource featureSource) {
    keepStoredPassword(
        featureSource.getAuthentication(),
        "select authentication->>'password' from feature_source where id = ?",
        featureSource.getId());
  }

  private void keepStoredPassword(ServiceAuthentication authentication, String sql, Object id) {
    if (authentication == null || StringUtils.isNotEmpty(authentication.getPassword())) {
      return;
    }
    List<String> storedPassword = jdbcTemplate.queryForList(sql, String.class, id);
    if (!storedPassword.isEmpty()) {
      authentication.setPassword(storedPassword.getFirst());
    }
  }
}
