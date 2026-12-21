/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;

/** Spring Data REST only exports annotated repositories and query methods. */
@PostgresIntegrationTest
@AutoConfigureMockMvc
class SpringDataRestExportIntegrationTest {
  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  @Test
  @WithMockUser(
      username = "admin",
      authorities = {Group.ADMIN})
  void only_annotated_repositories_and_query_methods_are_exported() throws Exception {
    // Password reset tokens: the repository has no @RepositoryRestResource
    mockMvc.perform(get(adminBasePath + "/temporaryTokens").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());

    // Only query methods annotated with @RestResource(exported = true) are offered under /search (PMD rule
    // ExplicitRestResourceExport). Without any, /search is not found.
    mockMvc.perform(get(adminBasePath + "/geo-services/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());
    mockMvc.perform(get(adminBasePath + "/feature-sources/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());
    mockMvc.perform(get(adminBasePath + "/uploads/search").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._links.findByCategory").exists())
        .andExpect(jsonPath("$._links.findByFilename").doesNotExist());
  }
}
