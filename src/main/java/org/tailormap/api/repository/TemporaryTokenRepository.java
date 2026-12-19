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
import org.tailormap.api.persistence.TemporaryToken;

// Password reset tokens: no @RepositoryRestResource, so not exported by Spring Data REST
public interface TemporaryTokenRepository extends JpaRepository<TemporaryToken, UUID> {
  long countByUsername(@NotNull String username);

  void deleteByExpirationTimeBefore(@NotNull ZonedDateTime time);
}
