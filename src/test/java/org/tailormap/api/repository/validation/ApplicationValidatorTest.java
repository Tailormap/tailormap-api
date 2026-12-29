/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.Errors;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.persistence.Configuration;
import org.tailormap.api.repository.ApplicationRepository;
import org.tailormap.api.repository.ConfigurationRepository;
import tools.jackson.databind.json.JsonMapper;

class ApplicationValidatorTest {
  private final ConfigurationRepository configurationRepository =
      mock(ConfigurationRepository.class, CALLS_REAL_METHODS);

  private final ApplicationValidator validator =
      new ApplicationValidator(mock(ApplicationRepository.class), configurationRepository);

  private int countCrsErrors(String crs) {
    Application application = new Application().setName("test").setCrs(crs);
    Errors errors = new BeanPropertyBindingResult(application, "application");
    validator.validate(application, errors);
    return errors.getFieldErrorCount("crs");
  }

  private void setSelectedCrses(String json) {
    Configuration configuration = new Configuration();
    configuration.setJsonValue(JsonMapper.shared().readTree(json));
    when(configurationRepository.findByKey(Configuration.SELECTED_COORDINATE_REFERENCE_SYSTEMS))
        .thenReturn(Optional.of(configuration));
  }

  @ParameterizedTest
  @ValueSource(strings = {"EPSG:3857", "EPSG:28992"})
  void should_accept_selected_crs(String crs) {
    setSelectedCrses("[{\"code\":\"EPSG:3857\"},{\"code\":\"EPSG:28992\"}]");
    assertEquals(0, countCrsErrors(crs));
  }

  @ParameterizedTest
  @ValueSource(strings = {"EPSG:4326", "EPSG:99999", "28992", ""})
  void should_reject_crs_that_is_not_selected(String crs) {
    setSelectedCrses("[{\"code\":\"EPSG:3857\"},{\"code\":\"EPSG:28992\"}]");
    assertEquals(1, countCrsErrors(crs));
  }

  @Test
  void should_reject_crs_when_selection_is_missing() {
    assertEquals(1, countCrsErrors("EPSG:28992"));
  }
}
