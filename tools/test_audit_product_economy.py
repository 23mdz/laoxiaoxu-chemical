#!/usr/bin/env python3
"""Regression tests for the V18 product-economy audit.

Run from the repository root:
    python tools/test_audit_product_economy.py
"""

from __future__ import annotations

import copy
import json
import tempfile
import unittest
from pathlib import Path

import audit_product_economy as audit

BASE = json.loads(audit.RELATIONS.read_text(encoding="utf-8"))


def _product(data: dict, product_id: str) -> dict:
    for product in data["products"]:
        if product["id"] == product_id:
            return product
    raise KeyError(product_id)


class ProductEconomyAuditTest(unittest.TestCase):
    def _audit_mutated(self, mutate) -> dict:
        data = copy.deepcopy(BASE)
        mutate(data)
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "relations.json"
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
        self.assertEqual(18, report["counts"]["products"])
        self.assertEqual(3, report["counts"]["recycling_routes"])

    def test_unreadable_json_is_an_error(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "broken.json"
            path.write_text("{", encoding="utf-8")
            with self.assertRaises(audit.AuditError):
                audit.audit(path)

    def test_missing_product_is_reported(self) -> None:
        report = self._audit_mutated(
            lambda data: data["products"].remove(_product(data, "salt"))
        )
        self.assertFailure(report, "products missing", "salt")

    def test_unknown_class_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "salt")["classes"][0] = "utility"

        self.assertFailure(self._audit_mutated(mutate), "unknown classes")

    def test_missing_recipe_consumer_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "polymer_adhesive")["use"]["recipe_consumers"].remove(
                "distillation_column_polymer"
            )

        self.assertFailure(self._audit_mutated(mutate), "use.recipe_consumers differs")

    def test_single_use_product_without_effect_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "protective_coating")["use"]["recipe_consumers"] = []

        self.assertFailure(self._audit_mutated(mutate), "single-use product")

    def test_world_effect_mismatch_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "ammonium_nitrate_fertilizer")["use"]["world_effect"] = "left-click"

        self.assertFailure(self._audit_mutated(mutate), "use.world_effect must match")

    def test_category_below_two_products_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "dynamite")["categories"].remove("agrochemical")

        self.assertFailure(self._audit_mutated(mutate), "category 'agrochemical'")

    def test_non_recyclable_product_needs_disposition(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "salt")["recycling"]["disposition"] = ""

        self.assertFailure(self._audit_mutated(mutate), "non-recyclable product")

    def test_route_edge_must_match_the_recipe(self) -> None:
        def mutate(data: dict) -> None:
            data["recycling_routes"][0]["edges"][0]["from"] = "polymer_pipe"

        self.assertFailure(self._audit_mutated(mutate), "does not consume polymer_pipe")

    def test_route_recipe_must_exist(self) -> None:
        def mutate(data: dict) -> None:
            data["recycling_routes"][0]["edges"][0]["recipe"] = "no_such_recipe"

        self.assertFailure(self._audit_mutated(mutate), "recipe 'no_such_recipe' does not exist")

    def test_product_route_list_must_match_route_participation(self) -> None:
        def mutate(data: dict) -> None:
            _product(data, "polymer_sheet")["recycling"]["routes"] = []

        self.assertFailure(self._audit_mutated(mutate), "recycling.routes must be")

    def test_fewer_than_three_routes_is_reported(self) -> None:
        def mutate(data: dict) -> None:
            data["recycling_routes"].pop()

        self.assertFailure(self._audit_mutated(mutate), "needs >= 3 routes")


if __name__ == "__main__":
    unittest.main(verbosity=2)
