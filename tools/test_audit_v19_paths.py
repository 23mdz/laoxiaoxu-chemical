#!/usr/bin/env python3
"""Regression tests for the V19 acquisition-path audit.

Run from the repository root:
    python tools/test_audit_v19_paths.py
"""

from __future__ import annotations

import copy
import json
import tempfile
import unittest
from pathlib import Path

import audit_v19_paths as audit

BASE = json.loads(audit.PATHS.read_text(encoding="utf-8"))


def _path(data: dict, path_id: str) -> dict:
    for path in data["paths"]:
        if path["id"] == path_id:
            return path
    raise KeyError(path_id)


def _path_by_item(data: dict, item: str) -> dict:
    for path in data["paths"]:
        if path["item"] == item:
            return path
    raise KeyError(item)


class V19PathAuditTest(unittest.TestCase):
    def _audit_mutated(self, mutate) -> dict:
        data = copy.deepcopy(BASE)
        mutate(data)
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "v19_paths.json"
            path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
            return audit.audit(path)

    def assertFailure(self, report: dict, *needles: str) -> None:
        self.assertFalse(report["ok"], "mutated data should fail the audit")
        joined = "\n".join(report["errors"])
        for needle in needles:
            self.assertIn(needle, joined)

    def test_shipped_data_passes(self) -> None:
        report = audit.audit()
        self.assertTrue(report["ok"], report["errors"])
        self.assertEqual(40, report["counts"]["paths"])
        self.assertEqual(6, report["counts"]["directions"])
        self.assertEqual(40, report["counts"]["criteria_passed"])
        self.assertTrue(all(value == 40 for value in report["criteria_counts"].values()),
                        report["criteria_counts"])

    def test_unreadable_json_is_an_error(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "broken.json"
            path.write_text("{", encoding="utf-8")
            with self.assertRaises(audit.AuditError):
                audit.audit(path)

    def test_missing_path_is_reported(self) -> None:
        report = self._audit_mutated(lambda data: data["paths"].pop())
        self.assertFailure(report, "expected exactly 40 paths", "got 39")

    def test_duplicate_item_target_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p02_sulfur")["item"] = "chemical:rock_salt"

        self.assertFailure(report := self._audit_mutated(mutate), "audited twice")
        self.assertFalse(report["ok"])

    def test_unknown_direction_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p01_rock_salt")["direction"] = "alchemy"

        self.assertFailure(self._audit_mutated(mutate), "unknown direction")

    def test_unknown_recipe_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path_by_item(data, "chemical:straw")["steps"][0]["recipe"] = "straw_from_moon"

        self.assertFailure(self._audit_mutated(mutate), "recipe 'straw_from_moon' does not exist")

    def test_recipe_that_does_not_yield_the_target_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path_by_item(data, "chemical:straw")["steps"][0]["recipe"] = "salt_from_brine"

        self.assertFailure(self._audit_mutated(mutate),
                           "final step does not yield the declared item")

    def test_unknown_guidance_reference_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p01_rock_salt")["guide"] = ["advancement:not_a_real_advancement"]

        self.assertFailure(self._audit_mutated(mutate),
                           "guidance reference 'advancement:not_a_real_advancement' does not exist")

    def test_missing_guidance_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p01_rock_salt")["guide"] = []

        self.assertFailure(self._audit_mutated(mutate), "needs at least one in-game guidance reference")

    def test_missing_world_source_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p01_rock_salt")["steps"][0]["block"] = "moon_ore"

        self.assertFailure(self._audit_mutated(mutate), "has no loot table")

    def test_wrong_loot_drop_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _path(data, "p01_rock_salt")["steps"][0]["block"] = "sulfur_ore"

        self.assertFailure(self._audit_mutated(mutate), "does not drop chemical:rock_salt")

    def test_gap_list_must_match_the_computed_universe(self) -> None:
        def mutate(data: dict) -> None:
            data["gaps"]["blocked_recipe"].append("chemical:not_a_real_gap")

        self.assertFailure(self._audit_mutated(mutate), "gaps.blocked_recipe differs")

    def test_removing_a_gap_cannot_hide_it(self) -> None:
        def mutate(data: dict) -> None:
            data["gaps"]["creative_only"] = []

        self.assertFailure(self._audit_mutated(mutate), "gaps.creative_only differs")

    def test_enabled_reaction_must_require_the_item(self) -> None:
        def mutate(data: dict) -> None:
            _path_by_item(data, "chemical:medication")["enables"] = ["brine_electrolysis"]

        self.assertFailure(self._audit_mutated(mutate), "is not a usable requirement for reaction")

    def test_legacy_reagent_bottle_ingredient_stays_out_of_recipes(self) -> None:
        # The three ore-powder recipes were migrated to the family bottle plus
        # forge:nbt variant; no shipped recipe may consume the hidden legacy
        # variant item again (that would lock the sulfur/calcium chains).
        for path in sorted((audit.DATA / "recipes").glob("*.json")):
            text = path.read_text(encoding="utf-8")
            self.assertNotIn('"chemical:reagent_bottle"', text, f"{path.name} consumes the legacy item")


if __name__ == "__main__":
    unittest.main()
