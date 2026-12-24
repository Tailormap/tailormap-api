/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.events;

import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.rest.core.annotation.HandleBeforeSave;
import org.springframework.data.rest.core.annotation.RepositoryEventHandler;
import org.springframework.stereotype.Component;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.TMFeatureSource;
import org.tailormap.api.persistence.json.ServiceAuthentication;
import org.tailormap.api.repository.FeatureSourceRepository;
import org.tailormap.api.repository.GeoServiceRepository;

/**
 * Passwords are never returned to the client (see {@link org.tailormap.api.security.ServiceAuthenticationMixin}), so a
 * client can't send the current password back on update. An empty password on update keeps the stored password.
 */
@Component
@RepositoryEventHandler
public class ServiceAuthenticationEventHandler {
  private final GeoServiceRepository geoServiceRepository;
  private final FeatureSourceRepository featureSourceRepository;

  public ServiceAuthenticationEventHandler(
      GeoServiceRepository geoServiceRepository, FeatureSourceRepository featureSourceRepository) {
    this.geoServiceRepository = geoServiceRepository;
    this.featureSourceRepository = featureSourceRepository;
  }

  // Spring Data REST keeps the persistence context open during a request, also when open-in-view is off. Finding the
  // entity returns the instance with the empty password of the request, so these queries select only the
  // authentication to read the stored value.

  @HandleBeforeSave
  public void keepGeoServicePassword(GeoService geoService) {
    keepStoredPassword(
        geoService.getAuthentication(), geoServiceRepository.findAuthenticationById(geoService.getId()));
  }

  @HandleBeforeSave
  public void keepFeatureSourcePassword(TMFeatureSource featureSource) {
    keepStoredPassword(
        featureSource.getAuthentication(),
        featureSourceRepository.findAuthenticationById(featureSource.getId()));
  }

  private static void keepStoredPassword(
      ServiceAuthentication authentication, Optional<ServiceAuthentication> stored) {
    if (authentication == null || StringUtils.isNotEmpty(authentication.getPassword())) {
      return;
    }
    stored.map(ServiceAuthentication::getPassword).ifPresent(authentication::setPassword);
  }
}
