/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.repository;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.history.RevisionRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.data.rest.core.annotation.RestResource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tailormap.api.persistence.GeoService;
import org.tailormap.api.persistence.Group;
import org.tailormap.api.persistence.json.ServiceAuthentication;

@PreAuthorize("hasAnyAuthority('" + Group.ADMIN + "', '" + Group.REFRESH_CAPABILITIES + "')")
@RepositoryRestResource(path = "geo-services", collectionResourceRel = "geo-services", itemResourceRel = "geo-service")
public interface GeoServiceRepository
    extends JpaRepository<GeoService, String>, RevisionRepository<GeoService, String, Long> {
  @Override
  @NonNull @PreAuthorize("hasAnyAuthority('"
      + Group.ADMIN
      + "', '"
      + Group.REFRESH_CAPABILITIES
      + "', '"
      + Group.ADMIN_STORIES
      + "')")
  Page<GeoService> findAll(@NonNull Pageable pageable);

  @Override
  @NonNull @PreAuthorize("permitAll()")
  Optional<GeoService> findById(@NonNull String id);

  /**
   * Find multiple geo-services. Example URL:
   * /api/admin/geo-services/search/findByIds?ids=openbasiskaart&amp;ids=at-basemap
   *
   * @param ids The ids to search for
   * @return The geo services matching the ids
   */
  @RestResource(exported = false)
  @NonNull @PreAuthorize("permitAll()")
  @Query("from GeoService s where id in :ids")
  List<GeoService> findByIds(@Param("ids") List<String> ids);

  /**
   * Find multiple geo-services except some. Example URL:
   * /api/admin/geo-services/search/getAllExcludingIds?ids=openbasiskaart&amp;ids=at-basemap
   *
   * <p>No geo services are returned if ids is an empty list.
   *
   * @param ids The ids not to include
   * @return All geo services except those matching the ids
   */
  @RestResource(exported = false)
  @NonNull @PreAuthorize("permitAll()")
  @Query("from GeoService s where id not in :ids")
  List<GeoService> getAllExcludingIds(@Param("ids") List<String> ids);

  /**
   * The stored authentication, for {@link org.tailormap.api.repository.events.ServiceAuthenticationEventHandler} to
   * keep it on update. Not exported, so Spring Data REST doesn't return it.
   */
  @RestResource(exported = false)
  @Query("select s.authentication from GeoService s where s.id = :id")
  Optional<ServiceAuthentication> findAuthenticationById(@Param("id") String id);
}
