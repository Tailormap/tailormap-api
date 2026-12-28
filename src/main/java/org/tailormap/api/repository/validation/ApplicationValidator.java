/*
 * Copyright (C) 2024 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.repository.validation;

import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;

@Component
public class ApplicationValidator implements Validator {
  private final ApplicationRepository applicationRepository;

  private final ConfigurationRepository configurationRepository;

  public ApplicationValidator(
      ApplicationRepository applicationRepository, ConfigurationRepository configurationRepository) {
    this.applicationRepository = applicationRepository;
    this.configurationRepository = configurationRepository;
  }

  @Override
  public boolean supports(@NonNull Class<?> clazz) {
    return Application.class.isAssignableFrom(clazz);
  }

  @Override
  public void validate(@NonNull Object target, @NonNull Errors errors) {
    Application app = (Application) target;
    Application existing = applicationRepository.findByName(app.getName());
    if (existing != null && !existing.getId().equals(app.getId())) {
      errors.rejectValue(
          "name", "duplicate", "Application with name \"%s\" already exists.".formatted(app.getName()));
    }
    // A missing CRS is already rejected by the @NotNull constraint
    if (app.getCrs() != null && !isSelectedCrs(app.getCrs())) {
      errors.rejectValue(
          "crs",
          "invalid",
          "Coordinate reference system \"%s\" is not one of the selected coordinate reference systems."
              .formatted(app.getCrs()));
    }
  }

  /** The selected CRSes are checked against the CRS catalogue when saved, so a selected CRS is always valid. */
  private boolean isSelectedCrs(String crs) {
    return configurationRepository
        // Don't use findJsonValueByKey(): only admins can call it, but stories admins can save applications too
        .findByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS)
        .map(Configuration::getJsonValue)
        .map(selected -> selected.valueStream()
            .anyMatch(item -> crs.equals(item.path("code").asString(""))))
        .orElse(false);
  }
}
