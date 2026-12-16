/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */

package org.tailormap.api.repository.events;

import org.springframework.data.rest.core.annotation.HandleAfterCreate;
import org.springframework.data.rest.core.annotation.HandleAfterDelete;
import org.springframework.data.rest.core.annotation.HandleAfterSave;
import org.springframework.data.rest.core.annotation.HandleBeforeCreate;
import org.springframework.data.rest.core.annotation.RepositoryEventHandler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.tailormap.api.configuration.base.IconResolver;
import org.tailormap.api.persistence.Upload;
import org.tailormap.api.persistence.UploadCategory;
import org.tailormap.api.security.CurrentUser;

@Component
@RepositoryEventHandler
public class UploadEventHandler {
  private final IconResolver iconResolver;

  public UploadEventHandler(IconResolver iconResolver) {
    this.iconResolver = iconResolver;
  }

  /**
   * Users who are not an admin (but a stories admin) may only add images. Other categories, such as drawing styles
   * and favicons, are used by all applications. A POST with the id of an existing upload would overwrite it.
   */
  @HandleBeforeCreate
  public void checkCreateAccess(Upload upload) {
    if (!CurrentUser.isAdmin() && (upload.getId() != null || upload.getCategory() != UploadCategory.IMAGE)) {
      throw new AccessDeniedException("Only new images can be uploaded");
    }
  }

  @HandleAfterCreate
  @HandleAfterSave
  @HandleAfterDelete
  public void clearIconResolverCache(Upload upload) {
    if (UploadCategory.THEME_FAVICON.equals(upload.getCategory())) {
      iconResolver.clearCache();
    }
  }
}
