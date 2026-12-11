/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.tailormap.api.persistence.json.CombinationList;

/** Validates attribute values against the combination lists of a feature type. */
public final class CombinationListValidator {
  private CombinationListValidator() {
    // Utility class
  }

  /**
   * Get the combination lists that contain one of the attributes.
   *
   * @param lists the combination lists
   * @param attributes the attribute names, such as the attributes in a request
   * @return the lists with at least one of the attributes, in the original order
   */
  public static List<CombinationList> getListsWithAnyAttribute(
      List<CombinationList> lists, Collection<String> attributes) {
    return lists.stream()
        .filter(list -> list.getAttributes().stream().anyMatch(attributes::contains))
        .toList();
  }

  /**
   * Validates the changed values against the combination lists that contain a changed attribute: in each such list
   * with at least two filled values, a row must match all filled values. An empty value always matches; a filled
   * value never matches an empty cell of a row ("not applicable"). Lists without a changed attribute are not checked,
   * so a feature with stored values that do not fit a list can still be edited as long as those values are not
   * changed.
   *
   * @param lists the combination lists to validate against
   * @param changedValues the attribute values from the request
   * @param currentValues the current values of the feature, for the attributes of the lists that are not in the
   *     request; empty for a new feature
   * @return a message naming the list, the attributes and the values when invalid, empty when valid
   */
  public static Optional<String> validate(
      List<CombinationList> lists, Map<String, Object> changedValues, Map<String, Object> currentValues) {
    for (CombinationList list : getListsWithAnyAttribute(lists, changedValues.keySet())) {
      List<String> attributes = list.getAttributes();
      List<String> values = new ArrayList<>(attributes.size());
      for (String attribute : attributes) {
        Object value = changedValues.containsKey(attribute)
            ? changedValues.get(attribute)
            : currentValues.get(attribute);
        values.add(toFilledString(value));
      }
      if (values.stream().filter(Objects::nonNull).count() < 2) {
        continue;
      }
      boolean matches = list.getRows().stream().anyMatch(row -> rowMatches(row, values));
      if (!matches) {
        return Optional.of(getMessage(attributes, values));
      }
    }
    return Optional.empty();
  }

  /** The value as string, or null when empty: null or blank. Values are compared as strings, so 3 matches "3". */
  private static String toFilledString(Object value) {
    if (value == null) {
      return null;
    }
    String s = value.toString();
    return s.isBlank() ? null : s;
  }

  private static boolean rowMatches(List<String> row, List<String> values) {
    for (int i = 0; i < values.size(); i++) {
      String value = values.get(i);
      if (value != null && (i >= row.size() || !value.equals(row.get(i)))) {
        return false;
      }
    }
    return true;
  }

  private static String getMessage(List<String> attributes, List<String> values) {
    List<String> filled = new ArrayList<>();
    for (int i = 0; i < attributes.size(); i++) {
      if (values.get(i) != null) {
        filled.add("%s \"%s\"".formatted(attributes.get(i), values.get(i)));
      }
    }
    return "Combination of values not allowed by combination list (%s): %s"
        .formatted(String.join(", ", attributes), String.join(", ", filled));
  }
}
