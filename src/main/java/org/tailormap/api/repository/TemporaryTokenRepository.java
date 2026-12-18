/*
 * Copyright (C) 2025 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository;

import jakarta.validation.constraints.NotNull;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.tailormap.api.persistence.TemporaryToken;

// Password reset tokens, not for the admin API
@RepositoryRestResource(exported = false)
public interface TemporaryTokenRepository extends JpaRepository<TemporaryToken, UUID> {
  long countByUsername(@NotNull String username);

  void deleteByExpirationTimeBefore(@NotNull ZonedDateTime time);
}
