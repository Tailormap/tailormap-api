/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.Stopwatch;
import org.junitpioneer.jupiter.displaynamegenerator.ReplaceCamelCaseAndUnderscoreAndNumber;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;

@AutoConfigureMockMvc
@Stopwatch
@PostgresIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayNameGeneration(ReplaceCamelCaseAndUnderscoreAndNumber.class)
@Execution(ExecutionMode.CONCURRENT)
class CoordinateReferenceSystemAdminControllerIntegrationTest {
  @Autowired
  private MockMvc mockMvc;

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  @Test
  @WithMockUser(username = "user")
  void requires_admin() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs")).andExpect(status().isForbidden());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void list_without_filter() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.total").value(greaterThan(5000)))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(50))
        .andExpect(jsonPath("$.items.length()").value(50))
        .andExpect(jsonPath("$.items[*].code").value(everyItem(startsWith("EPSG:"))))
        .andExpect(jsonPath("$.items[*].code").value(not(hasItem("EPSG:900913"))));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void filter_on_code() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "3447"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.code == 'EPSG:3447')].name").value("ETRS89 / Belgian Lambert 2005"))
        .andExpect(jsonPath("$.items[?(@.code == 'EPSG:3447')].type").value("projected"))
        .andExpect(jsonPath("$.items[?(@.code == 'EPSG:3447')].unit").value("m"))
        .andExpect(
            jsonPath("$.items[?(@.code == 'EPSG:3447')].areaOfUse").isNotEmpty());
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void filter_on_full_code_case_insensitive() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "epsg:28992"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].code").value("EPSG:28992"))
        .andExpect(jsonPath("$.items[0].name").value("Amersfoort / RD New"));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void filter_on_name() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "belgian"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(greaterThan(1)))
        .andExpect(jsonPath("$.items[*].code").value(hasItem("EPSG:3447")))
        .andExpect(jsonPath("$.items[*].code").value(hasItem("EPSG:31370")));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void list_has_datum_shift() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "EPSG:28992"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].hasDatumShift").value(true));

    // NAD27(76)
    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "EPSG:4608"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].hasDatumShift").value(false));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void filter_on_type() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs")
            .param("filter", "WGS 84")
            .param("type", "geographic")
            .param("size", "1000"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[*].type").value(everyItem(is("geographic"))))
        .andExpect(jsonPath("$.items[*].code").value(hasItem("EPSG:4326")))
        // 3D geographic CRSes are not in the catalogue
        .andExpect(jsonPath("$.items[*].code").value(not(hasItem("EPSG:4979"))));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void paging() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs")
            .param("filter", "belgian")
            .param("page", "1")
            .param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.size").value(1))
        .andExpect(jsonPath("$.items.length()").value(1));

    mockMvc.perform(get(adminBasePath + "/crs").param("filter", "belgian").param("page", "1000"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(greaterThan(1)))
        .andExpect(jsonPath("$.items.length()").value(0));
  }

  @ParameterizedTest
  @ValueSource(strings = {"page=-1", "size=0", "size=1001", "type=vertical"})
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void invalid_parameters(String query) throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs?" + query))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void get_details_projected() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs/EPSG:3447"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value("EPSG:3447"))
        .andExpect(jsonPath("$.name").value("ETRS89 / Belgian Lambert 2005"))
        .andExpect(jsonPath("$.type").value("projected"))
        .andExpect(jsonPath("$.unit").value("m"))
        .andExpect(jsonPath("$.definition").value(startsWith("PROJCS[")))
        .andExpect(jsonPath("$.hasDatumShift").value(true))
        // Belgium, roughly
        .andExpect(jsonPath("$.wgs84Bounds.minx").value(greaterThan(2.0)))
        .andExpect(jsonPath("$.wgs84Bounds.miny").value(greaterThan(49.0)))
        // false easting 150328, false northing 166262
        .andExpect(jsonPath("$.bounds.minx").value(greaterThan(0.0)))
        .andExpect(jsonPath("$.bounds.maxx").value(lessThan(400000.0)))
        .andExpect(jsonPath("$.bounds.miny").value(greaterThan(0.0)))
        .andExpect(jsonPath("$.bounds.maxy").value(lessThan(400000.0)));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void get_details_rd_has_datum_shift() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs/epsg:28992"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("EPSG:28992"))
        .andExpect(jsonPath("$.definition").value(containsString("TOWGS84[")))
        .andExpect(jsonPath("$.hasDatumShift").value(true));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void get_details_geographic_bounds_are_longitude_first() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs/EPSG:4326"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.type").value("geographic"))
        .andExpect(jsonPath("$.definition").value(startsWith("GEOGCS[")))
        .andExpect(jsonPath("$.hasDatumShift").value(true))
        .andExpect(jsonPath("$.bounds.minx").value(-180.0))
        .andExpect(jsonPath("$.bounds.maxx").value(180.0))
        .andExpect(jsonPath("$.bounds.miny").value(-90.0))
        .andExpect(jsonPath("$.bounds.maxy").value(90.0));
  }

  @Test
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void get_details_polar_can_be_formatted() throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs/EPSG:3031"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.definition").value(startsWith("PROJCS[")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"EPSG:999999", "EPSG:900913", "EPSG:5709", "28992", "FOO:28992", "doesNotExist"})
  @WithMockUser(
      username = "tm-admin",
      authorities = {Group.ADMIN})
  void get_details_unknown(String code) throws Exception {
    mockMvc.perform(get(adminBasePath + "/crs/" + code))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value(404));
  }
}
