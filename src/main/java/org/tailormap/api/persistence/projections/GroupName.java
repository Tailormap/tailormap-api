/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.projections;

import org.springframework.data.rest.core.config.Projection;
import org.tailormap.api.persistence.Group;

/** What a group picker needs, the only group properties a stories admin can read. */
@Projection(
    name = "groupName",
    types = {Group.class})
public interface GroupName {
  String getName();

  String getLabel();

  boolean isSystemGroup();
}
