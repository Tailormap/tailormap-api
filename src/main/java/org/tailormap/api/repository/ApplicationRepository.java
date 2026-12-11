/*
 * Copyright (C) 2021 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository;

import java.util.Optional;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.history.RevisionRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tailormap.api.persistence.Application;
import org.tailormap.api.security.annotation.PreAuthorizeAdmin;
import org.tailormap.api.security.annotation.PreAuthorizeAdminOrStoriesAdmin;

@PreAuthorizeAdmin
public interface ApplicationRepository
    extends JpaRepository<Application, Long>, RevisionRepository<Application, Long, Long> {
  @PreAuthorize("permitAll()")
  Application findByName(String name);

  @PreAuthorize("permitAll()")
  @Override
  @NonNull Optional<Application> findById(@NonNull Long aLong);

  // Stories admins may manage stories applications, see ApplicationEventHandler for the check on the application type

  @PreAuthorizeAdminOrStoriesAdmin
  @Override
  @NonNull Page<Application> findAll(@NonNull Pageable pageable);

  @PreAuthorizeAdminOrStoriesAdmin
  @Override
  @NonNull <S extends Application> S save(@NonNull S entity);

  @PreAuthorizeAdminOrStoriesAdmin
  @Override
  void delete(@NonNull Application entity);

  @PreAuthorizeAdminOrStoriesAdmin
  @Override
  void deleteById(@NonNull Long id);
}
