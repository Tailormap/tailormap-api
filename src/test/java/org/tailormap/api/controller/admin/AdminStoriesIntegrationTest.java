/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.controller.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.tailormap.api.TestJson.json;
import static org.tailormap.api.TestRequestProcessor.setServletPath;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.tailormap.api.annotation.PostgresIntegrationTest;
import org.tailormap.api.persistence.Group;
import org.tailormap.api.persistence.UploadCategory;
import tools.jackson.databind.json.JsonMapper;

/** A stories admin can only use what the stories editor needs and only change stories applications and add images. */
@PostgresIntegrationTest
@AutoConfigureMockMvc
class AdminStoriesIntegrationTest {
  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  private static final String LAYER_ID = "lyr:snapshot-geoserver:postgis:begroeidterreindeel";

  @Value("${tailormap-api.admin.base-path}")
  private String adminBasePath;

  @Value("${tailormap-api.base-path}")
  private String apiBasePath;

  private long createApplication(String name, String applicationType) throws Exception {
    String response = mockMvc.perform(post(adminBasePath + "/applications")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", name, "crs", "EPSG:3857", "applicationType", applicationType))))
        .andExpect(status().isCreated())
        .andReturn()
        .getResponse()
        .getContentAsString();
    return JsonMapper.shared().readTree(response).get("id").asLong();
  }

  private long getApplicationId(String name) {
    Long id = jdbcTemplate.queryForObject("select id from application where name = ?", Long.class, name);
    return id == null ? -1 : id;
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void can_read_what_the_stories_editor_needs() throws Exception {
    mockMvc.perform(get(adminBasePath + "/catalogs/main")).andExpect(status().isOk());
    mockMvc.perform(get(adminBasePath + "/groups").param("size", "1000").param("projection", "groupName"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._embedded.groups[?(@.name == 'admin')].systemGroup")
            .value(true))
        .andExpect(jsonPath("$._embedded.groups[?(@.name == 'test-foo')].systemGroup")
            .value(false))
        .andExpect(
            jsonPath("$._embedded.groups[*].additionalProperties").isEmpty())
        .andExpect(jsonPath("$._embedded.groups[*].notes").isEmpty());
    mockMvc.perform(get(adminBasePath + "/applications").param("size", "1000"))
        .andExpect(status().isOk());
    mockMvc.perform(get(adminBasePath + "/geo-services").param("projection", "summary"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._embedded['geo-services']").isNotEmpty());
    mockMvc.perform(get(adminBasePath + "/feature-sources").param("projection", "summary"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._embedded['feature-sources']").isNotEmpty());
    // Passwords are never returned (HTM-2273)
    mockMvc.perform(get(adminBasePath + "/geo-services/openbasiskaart-proxied"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.authentication.password").doesNotExist());
    mockMvc.perform(get(adminBasePath + "/feature-sources"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$._embedded['feature-sources'][*].authentication.password")
            .isEmpty());
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void cannot_use_other_admin_endpoints() throws Exception {
    mockMvc.perform(patch(adminBasePath + "/geo-services/snapshot-geoserver")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("title", "Changed by stories admin"))))
        .andExpect(status().isForbidden());
    // Other properties of groups are admin-only
    mockMvc.perform(get(adminBasePath + "/groups")).andExpect(status().isForbidden());
    mockMvc.perform(get(adminBasePath + "/groups").param("projection", "other"))
        .andExpect(status().isForbidden());
    mockMvc.perform(get(adminBasePath + "/groups/admin")).andExpect(status().isForbidden());
    mockMvc.perform(get(adminBasePath + "/groups/admin/members")).andExpect(status().isForbidden());
    mockMvc.perform(get(adminBasePath + "/users")).andExpect(status().isForbidden());
    mockMvc.perform(get(adminBasePath + "/events/admin-stories-test")).andExpect(status().isForbidden());
    mockMvc.perform(put(adminBasePath + "/catalogs/main")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("nodes", List.of()))))
        .andExpect(status().isForbidden());
    mockMvc.perform(post(adminBasePath + "/groups")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "admin-stories-test"))))
        .andExpect(status().isForbidden());
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void can_manage_stories_application() throws Exception {
    long id = createApplication("admin-stories-test-story", "stories");
    String url = adminBasePath + "/applications/" + id;

    mockMvc.perform(patch(url)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of(
                "title",
                "My story",
                "authorizationRules",
                List.of(Map.of(
                    "groupName", Group.AUTHENTICATED, "decisions", Map.of("read", "allow")))))))
        .andExpect(status().is2xxSuccessful());
    mockMvc.perform(get(url))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("My story"))
        .andExpect(jsonPath("$.authorizationRules[0].groupName").value(Group.AUTHENTICATED));

    // A stories application can't be turned into a regular application
    mockMvc.perform(patch(url)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("applicationType", "application"))))
        .andExpect(status().isForbidden());

    mockMvc.perform(delete(url).with(csrf())).andExpect(status().isNoContent());
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void cannot_manage_other_applications() throws Exception {
    mockMvc.perform(post(adminBasePath + "/applications")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "admin-stories-test-app", "crs", "EPSG:3857"))))
        .andExpect(status().isForbidden());

    String url = adminBasePath + "/applications/" + getApplicationId("default");
    mockMvc.perform(patch(url)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("title", "Changed by stories admin"))))
        .andExpect(status().isForbidden());
    // Also not by changing the type to stories
    mockMvc.perform(patch(url)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("applicationType", "stories"))))
        .andExpect(status().isForbidden());
    mockMvc.perform(put(url).with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(
                Map.of("name", "default", "crs", "EPSG:3857", "title", "Changed by stories admin"))))
        .andExpect(status().isForbidden());
    // A create with the id of an existing application would overwrite it
    mockMvc.perform(post(adminBasePath + "/applications")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of(
                "id",
                getApplicationId("default"),
                "version",
                jdbcTemplate.queryForObject(
                    "select version from application where name = 'default'", Long.class),
                "name",
                "default",
                "crs",
                "EPSG:3857",
                "title",
                "Changed by stories admin",
                "applicationType",
                "stories"))))
        .andExpect(status().isForbidden());
    mockMvc.perform(delete(url).with(csrf())).andExpect(status().isForbidden());

    mockMvc.perform(get(url))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title")
            .value(jdbcTemplate.queryForObject(
                "select title from application where name = 'default'", String.class)))
        .andExpect(jsonPath("$.applicationType").value("application"));
  }

  /** A stories application with one layer, readable by authenticated users. */
  private long createStoryWithLayer(String name, Map<String, Object> layerSettings) throws Exception {
    long id = createApplication(name, "stories");
    mockMvc.perform(patch(adminBasePath + "/applications/" + id)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of(
                "contentRoot",
                Map.of(
                    "layerNodes",
                    List.of(
                        Map.of(
                            "objectType",
                            "AppTreeLevelNode",
                            "id",
                            "root",
                            "root",
                            true,
                            "title",
                            "Layers",
                            "childrenIds",
                            List.of(LAYER_ID)),
                        Map.of(
                            "objectType",
                            "AppTreeLayerNode",
                            "id",
                            LAYER_ID,
                            "serviceId",
                            "snapshot-geoserver",
                            "layerName",
                            "postgis:begroeidterreindeel",
                            "visible",
                            true))),
                "settings",
                Map.of("layerSettings", Map.of(LAYER_ID, layerSettings)),
                "authorizationRules",
                List.of(Map.of(
                    "groupName", Group.AUTHENTICATED, "decisions", Map.of("read", "allow")))))))
        .andExpect(status().is2xxSuccessful());

    return id;
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void cannot_make_a_layer_editable() throws Exception {
    long id = createStoryWithLayer("admin-stories-test-editable", Map.of("editable", true));

    String layerUrl = apiBasePath + "/app/admin-stories-test-editable/layer/" + LAYER_ID;
    mockMvc.perform(get(layerUrl + "/describe").with(setServletPath(layerUrl + "/describe")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.editable").value(false));
    // Editing and attachments in stories applications are refused, before the feature is looked up
    String deleteUrl = layerUrl + "/edit/feature/begroeidterreindeel.does-not-exist";
    mockMvc.perform(delete(deleteUrl).with(csrf()).with(setServletPath(deleteUrl)))
        .andExpect(status().isBadRequest());

    mockMvc.perform(delete(adminBasePath + "/applications/" + id).with(csrf()))
        .andExpect(status().isNoContent());
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void cannot_publish_restricted_uploads_in_a_layer_description() throws Exception {
    // An upload attached to another layer, which the layer of the story doesn't have in its service descriptions
    UUID uploadId = jdbcTemplate.queryForObject(
        "select id from upload where category = 'layer-attached-file' and filename = 'pdok_logo.png'",
        UUID.class);
    long id = createStoryWithLayer(
        "admin-stories-test-description", Map.of("description", "![logo](upload://" + uploadId + ")"));

    String url = apiBasePath + "/app/admin-stories-test-description/layer/" + LAYER_ID + "/uploads/"
        + UploadCategory.LAYER_ATTACHED_FILE + "/" + uploadId;
    mockMvc.perform(get(url).with(setServletPath(url))).andExpect(status().isBadRequest());

    mockMvc.perform(delete(adminBasePath + "/applications/" + id).with(csrf()))
        .andExpect(status().isNoContent());
  }

  private String upload(Map<String, Object> upload) {
    Map<String, Object> body = new HashMap<>(Map.of(
        "filename",
        "story.png",
        "mimeType",
        "image/png",
        "content",
        Base64.getEncoder().encodeToString("not really a png".getBytes(StandardCharsets.UTF_8))));
    body.putAll(upload);
    return json(body);
  }

  @Test
  @WithMockUser(
      username = "admin-stories",
      authorities = {Group.ADMIN_STORIES})
  void can_only_upload_new_images() throws Exception {
    mockMvc.perform(post(adminBasePath + "/uploads")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(upload(Map.of("category", "IMAGE"))))
        .andExpect(status().isCreated());

    // Drawing styles, favicons and other categories are used by all applications
    mockMvc.perform(post(adminBasePath + "/uploads")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(upload(Map.of("category", "DRAWING_STYLE", "mimeType", "application/json"))))
        .andExpect(status().isForbidden());

    // A create with the id of an existing upload would overwrite it
    Map<String, Object> existing =
        jdbcTemplate.queryForMap("select id, filename from upload where category = 'app-logo' limit 1");
    mockMvc.perform(post(adminBasePath + "/uploads")
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(upload(Map.of("id", existing.get("id").toString(), "category", "IMAGE"))))
        .andExpect(status().isForbidden());
    assertEquals(
        existing.get("filename"),
        jdbcTemplate.queryForObject(
            "select filename from upload where id = ?", String.class, existing.get("id")));
  }
}
