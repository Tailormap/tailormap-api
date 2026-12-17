/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.tailormap.api.persistence.Group;

public final class CurrentUser {
  private CurrentUser() {}

  /** Whether the user of the current request is a full admin (not only a partial admin such as admin-stories). */
  public static boolean isAdmin() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    return authentication != null
        && authentication.getAuthorities().stream().anyMatch(a -> Group.ADMIN.equals(a.getAuthority()));
  }
}
