/*
 * Copyright (C) 2026 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.tailormap.api.persistence.helper.CombinationListValidator.validate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.tailormap.api.persistence.json.CombinationList;

class CombinationListValidatorTest {
  private static final CombinationList GROUP_SPECIES = new CombinationList()
      .attributes(List.of("group", "species"))
      .rows(List.of(List.of("Birds", "House sparrow"), List.of("Mammals", "Badger")));

  private static final CombinationList GROUP_STAGE = new CombinationList()
      .attributes(List.of("group", "stage"))
      .rows(List.of(List.of("Birds", "Egg"), List.of("Birds", "Adult"), List.of("Mammals", "Adult")));

  private static final List<CombinationList> LISTS = List.of(GROUP_SPECIES, GROUP_STAGE);

  /** Three attributes, the second row is the only one with c = q for a = 1. */
  private static final CombinationList ABC = new CombinationList()
      .attributes(List.of("a", "b", "c"))
      .rows(List.of(List.of("1", "x", "p"), List.of("1", "y", "q"), List.of("2", "x", "q")));

  /** A map which allows null values, unlike Map.of(). */
  private static Map<String, Object> values(Object... keysAndValues) {
    Map<String, Object> map = new HashMap<>();
    for (int i = 0; i < keysAndValues.length; i += 2) {
      map.put((String) keysAndValues[i], keysAndValues[i + 1]);
    }
    return map;
  }

  @Test
  void changed_value_not_matching_current_value() {
    assertEquals(
        Optional.of("Combination of values not allowed by combination list (group, species): group \"Birds\","
            + " species \"Badger\""),
        validate(LISTS, values("species", "Badger"), values("group", "Birds")));
  }

  @Test
  void changed_value_matching_current_value() {
    assertTrue(validate(LISTS, values("species", "Badger"), values("group", "Mammals"))
        .isEmpty());
  }

  @Test
  void empty_current_value_matches() {
    assertTrue(validate(LISTS, values("group", "Mammals"), values("species", "Badger", "stage", null))
        .isEmpty());
  }

  @Test
  void second_list_not_matching() {
    assertEquals(
        Optional.of("Combination of values not allowed by combination list (group, stage): group \"Mammals\","
            + " stage \"Egg\""),
        validate(LISTS, values("group", "Mammals"), values("stage", "Egg")));
  }

  @Test
  void single_filled_value_is_not_checked() {
    assertTrue(validate(LISTS, values("group", "Unknown"), values()).isEmpty());
  }

  @Test
  void list_without_changed_attribute_is_not_checked() {
    assertTrue(validate(LISTS, values("remark", "x"), values("group", "Birds", "species", "Badger"))
        .isEmpty());
  }

  @Test
  void clearing_a_value_is_valid() {
    Map<String, Object> current = values("group", "Birds", "species", "Badger");
    assertTrue(validate(LISTS, values("species", ""), current).isEmpty());
    assertTrue(validate(LISTS, values("species", null), current).isEmpty());
  }

  @Test
  void changed_value_overrides_current_value() {
    assertTrue(validate(LISTS, values("group", "Mammals", "species", "Badger"), values("group", "Birds"))
        .isEmpty());
  }

  @Test
  void empty_value_between_filled_values_matches() {
    assertTrue(validate(List.of(ABC), values("a", "1", "c", "q"), values()).isEmpty());
    assertEquals(
        Optional.of("Combination of values not allowed by combination list (a, b, c): a \"2\", c \"p\""),
        validate(List.of(ABC), values("a", "2", "c", "p"), values()));
  }

  @Test
  void values_compared_as_strings() {
    CombinationList numbers =
        new CombinationList().attributes(List.of("code", "amount")).rows(List.of(List.of("A", "3")));
    assertTrue(validate(List.of(numbers), values("code", "A", "amount", 3), values())
        .isEmpty());
    // Row values of an integer attribute must be canonical: "03" is not 3
    CombinationList leadingZero =
        new CombinationList().attributes(List.of("code", "amount")).rows(List.of(List.of("A", "03")));
    assertTrue(validate(List.of(leadingZero), values("code", "A", "amount", 3), values())
        .isPresent());
  }

  @Test
  void filled_value_does_not_match_empty_cell() {
    CombinationList tree = new CombinationList()
        .attributes(List.of("present", "opening", "outcome"))
        .rows(List.of(
            List.of("No", "", "Absent"),
            List.of("Yes", "Yes", "Unsuitable"),
            List.of("Yes", "No", "Suitable")));
    assertTrue(validate(List.of(tree), values("present", "No", "outcome", "Absent"), values())
        .isEmpty());
    assertTrue(validate(List.of(tree), values("present", "No", "opening", null), values())
        .isEmpty());
    assertEquals(
        Optional.of("Combination of values not allowed by combination list (present, opening, outcome): present"
            + " \"No\", opening \"Yes\""),
        validate(List.of(tree), values("opening", "Yes"), values("present", "No")));
  }

  @Test
  void no_lists() {
    assertTrue(validate(List.of(), values("group", "Birds"), values()).isEmpty());
  }
}
