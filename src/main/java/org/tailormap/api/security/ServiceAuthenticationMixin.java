/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.security;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.boot.jackson.JacksonMixin;
import org.tailormap.api.persistence.json.ServiceAuthentication;

/**
 * Passwords of geo services and feature sources are accepted in requests but never returned in API responses or
 * server-sent events. This applies to the Spring MVC and Spring Data REST JSON mappers, not to the mapper Hibernate
 * uses to store the JSON column, so the password is still saved.
 *
 * @see org.tailormap.api.repository.events.ServiceAuthenticationEventHandler
 */
@JacksonMixin(ServiceAuthentication.class)
public abstract class ServiceAuthenticationMixin {
  @JsonProperty(value = "password", access = JsonProperty.Access.WRITE_ONLY)
  abstract String getPassword();
}
