#!/usr/bin/env python3
"""Regression tests for the V9 multiblock audit.

Run from the repository root:
    python tools/test_audit_multiblocks.py
"""

from __future__ import annotations

import copy
import json
import shutil
import tempfile
import unittest
from pathlib import Path

import audit_multiblocks as audit

REPO = Path(__file__).resolve().parents[1]
LARGE = "data/chemical/multiblocks/large_reactor.json"
TOWER = "data/chemical/multiblocks/distillation_tower.json"


def build_minimal_root(dest: Path) -> None:
    """A tiny repository tree with only the files the audit reads."""
    src_res = REPO / "src" / "main" / "resources"
    dst_res = dest / "src" / "main" / "resources"
    shutil.copytree(src_res / "data" / "chemical" / "multiblocks",
                    dst_res / "data" / "chemical" / "multiblocks")
    (dst_res / "data" / "chemical" / "recipes").mkdir(parents=True, exist_ok=True)
    shutil.copy2(src_res / "data" / "chemical" / "recipes" / "multiblock_controller.json",
                 dst_res / "data" / "chemical" / "recipes" / "multiblock_controller.json")
    (dst_res / "assets" / "chemical" / "blockstates").mkdir(parents=True, exist_ok=True)
    for name in ("multiblock_controller.json", "polymer_insulation_block.json"):
        shutil.copy2(src_res / "assets" / "chemical" / "blockstates" / name,
                     dst_res / "assets" / "chemical" / "blockstates" / name)
    (dst_res / "assets" / "chemical" / "models" / "item").mkdir(parents=True, exist_ok=True)
    shutil.copy2(src_res / "assets" / "chemical" / "models" / "item" / "multiblock_controller.json",
                 dst_res / "assets" / "chemical" / "models" / "item" / "multiblock_controller.json")
    shutil.copytree(src_res / "assets" / "chemical" / "lang",
                    dst_res / "assets" / "chemical" / "lang")

    src_java = REPO / "src" / "main" / "java" / "com" / "chemical"
    dst_java = dest / "src" / "main" / "java" / "com" / "chemical"
    shutil.copytree(src_java / "core" / "multiblock", dst_java / "core" / "multiblock")
    shutil.copytree(src_java / "apparatus" / "multiblock", dst_java / "apparatus" / "multiblock")
    for rel in (
        "ChemicalRegistries.java",
        "blockentity/MultiblockControllerBlockEntity.java",
        "command/MultiblockCommands.java",
        "block/MultiblockControllerBlock.java",
    ):
        target = dst_java / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src_java / rel, target)


class MultiblockAuditTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls._tmp.name)
        build_minimal_root(cls.root)
        cls.base = {}
        for rel in (LARGE, TOWER):
            cls.base[rel] = (cls.root / "src" / "main" / "resources" / rel).read_text(encoding="utf-8")

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    # ------------------------------------------------------------- helpers ---

    def mutate(self, rel: str, change) -> dict[str, str]:
        data = json.loads(copy.deepcopy(self.base[rel]))
        change(data)
        return {rel: json.dumps(data, ensure_ascii=False, indent=2)}

    def audit_with(self, overrides=None, root=None) -> dict:
        return audit.audit(root=root or self.root, patterns_override=overrides)

    def assert_error(self, report: dict, *needles: str) -> None:
        self.assertFalse(report["ok"], "mutated data should fail the audit")
        joined = "\n".join(report["errors"])
        for needle in needles:
            self.assertIn(needle, joined)

    # --------------------------------------------------------- shipped data ---

    def test_shipped_patterns_pass(self) -> None:
        report = audit.audit()
        self.assertTrue(report["ok"], report["errors"])
        self.assertGreaterEqual(report["counts"]["patterns"], 2)
        ids = {pattern["id"] for pattern in report["patterns"]}
        self.assertIn("chemical:large_reactor", ids)
        self.assertIn("chemical:distillation_tower", ids)
        self.assertEqual([], report["warnings"])

    def test_minimal_tree_passes(self) -> None:
        report = self.audit_with()
        self.assertTrue(report["ok"], report["errors"])
        self.assertEqual(2, report["counts"]["patterns"])
        self.assertEqual(10, report["counts"]["languages"])
        self.assertGreaterEqual(report["counts"]["diagnostic_codes"], 20)

    # ---------------------------------------------------------- pattern data ---

    def test_invalid_json_is_an_error(self) -> None:
        report = self.audit_with({LARGE: "{not json"})
        self.assert_error(report, "invalid JSON")

    def test_top_level_must_be_an_object(self) -> None:
        report = self.audit_with({LARGE: "[]"})
        self.assert_error(report, "top-level JSON value must be an object")

    def test_schema_version_is_checked(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("schema", 2)))
        self.assert_error(report, "schema")

    def test_unknown_top_level_property_is_an_error(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("surprise", 1)))
        self.assert_error(report, "unknown top-level")

    def test_id_must_match_resource_path(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("id", "chemical:other")))
        self.assert_error(report, "id must be chemical:large_reactor")

    def test_controller_id_is_checked(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("controller", "chemical:controller")))
        self.assert_error(report, "controller must be chemical:multiblock_controller")

    def test_base_kind_is_checked(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("base_kind", "steam_turbine")))
        self.assert_error(report, "base_kind")

    def test_maturity_is_checked(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("maturity", "beta")))
        self.assert_error(report, "maturity")

    def test_axis_span_is_limited(self) -> None:
        def change(doc):
            doc["bounds"]["max"][0] = 5  # span x = 8
            for layer in doc["layers"]:
                layer["rows"] = [row + "SS" for row in layer["rows"]]
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "each axis span")

    def test_missing_layer_is_an_error(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d["layers"].pop(1)))
        self.assert_error(report, "missing layer y=1")

    def test_row_width_must_match_bounds(self) -> None:
        def change(doc):
            doc["layers"][0]["rows"][0] = "SSSS"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "columns; expected 5")

    def test_unknown_legend_symbol_is_an_error(self) -> None:
        def change(doc):
            doc["layers"][1]["rows"][1] = "SIIQS"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "unknown legend symbol 'Q'")

    def test_controller_cell_must_be_at_origin(self) -> None:
        def change(doc):
            doc["layers"][0]["rows"][5] = "....C"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "controller cell must be at (0,0,0)")

    def test_missing_controller_cell_is_an_error(self) -> None:
        def change(doc):
            doc["layers"][0]["rows"][5] = "....."
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "exactly one controller cell")

    def test_legend_controller_combines_with_other_rule(self) -> None:
        def change(doc):
            doc["legend"]["C"]["air"] = True
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "combines controller")

    def test_unknown_legend_property_is_an_error(self) -> None:
        def change(doc):
            doc["legend"]["S"]["glow"] = True
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "unknown propert")

    def test_duplicate_port_name_is_an_error(self) -> None:
        def change(doc):
            doc["ports"][1]["name"] = "feed"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "duplicate port name")

    def test_duplicate_port_face_is_an_error(self) -> None:
        def change(doc):
            doc["ports"][1]["face"] = "front"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "reuses face")

    def test_port_type_and_direction_are_checked(self) -> None:
        def change(doc):
            doc["ports"][0]["type"] = "GAS"
            doc["ports"][0]["direction"] = "SIDEWAYS"
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "type must be LIQUID", "direction must be IN or OUT")

    def test_ports_must_have_at_least_one_entry(self) -> None:
        report = self.audit_with(self.mutate(LARGE, lambda d: d.__setitem__("ports", [])))
        self.assert_error(report, "ports must declare 1..6")

    def test_stage_count_is_only_for_distillation(self) -> None:
        def change(doc):
            doc["scaling"]["stage_count"] = {"mode": "fixed", "value": 10}
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "stage_count is only supported")

    def test_stage_ramp_value_bounds_are_checked(self) -> None:
        def change(doc):
            doc["scaling"]["stage_count"]["value"] = 500
        report = self.audit_with(self.mutate(TOWER, change))
        self.assert_error(report, "per_shell_layer value")

    def test_unregistered_chemical_material_is_an_error(self) -> None:
        def change(doc):
            doc["legend"]["X"] = {"blocks": ["chemical:not_a_block"]}
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "chemical:not_a_block", "not a registered chemical block")

    def test_unknown_external_material_is_a_warning_only(self) -> None:
        def change(doc):
            doc["legend"]["X"] = {"blocks": ["othermod:unknown_block"]}
        report = self.audit_with(self.mutate(LARGE, change))
        self.assertTrue(report["ok"], report["errors"])
        self.assertTrue(any("othermod:unknown_block" in warning for warning in report["warnings"]))
        self.assertEqual([], report["errors"])

    def test_minecraft_air_is_not_a_legend_material(self) -> None:
        def change(doc):
            doc["legend"]["S"]["blocks"].append("minecraft:air")
        report = self.audit_with(self.mutate(LARGE, change))
        self.assert_error(report, "must not list minecraft:air")

    # ------------------------------------------------------ controller assets ---

    def test_missing_controller_recipe_fails(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            (root / "src" / "main" / "resources" / "data" / "chemical" / "recipes"
             / "multiblock_controller.json").unlink()
            report = self.audit_with(root=root)
            self.assert_error(report, "missing controller recipe")

    def test_missing_controller_blockstate_fails(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            (root / "src" / "main" / "resources" / "assets" / "chemical" / "blockstates"
             / "multiblock_controller.json").unlink()
            report = self.audit_with(root=root)
            self.assert_error(report, "missing controller blockstate")

    def test_missing_controller_item_model_fails(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            (root / "src" / "main" / "resources" / "assets" / "chemical" / "models" / "item"
             / "multiblock_controller.json").unlink()
            report = self.audit_with(root=root)
            self.assert_error(report, "missing controller item model")

    def test_controller_recipe_result_must_be_the_controller(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            recipe_path = (root / "src" / "main" / "resources" / "data" / "chemical" / "recipes"
                           / "multiblock_controller.json")
            recipe = json.loads(recipe_path.read_text(encoding="utf-8"))
            recipe["result"]["item"] = "chemical:controller"
            recipe_path.write_text(json.dumps(recipe, ensure_ascii=False, indent=2), encoding="utf-8")
            report = self.audit_with(root=root)
            self.assert_error(report, "recipe result must be chemical:multiblock_controller")

    def test_missing_ui_language_key_fails(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            lang_path = root / "src" / "main" / "resources" / "assets" / "chemical" / "lang" / "en_us.json"
            lang = json.loads(lang_path.read_text(encoding="utf-8"))
            lang.pop("chemical.multiblock.button.assemble")
            lang_path.write_text(json.dumps(lang, ensure_ascii=False, indent=2), encoding="utf-8")
            report = self.audit_with(root=root)
            self.assert_error(report, "missing or empty key chemical.multiblock.button.assemble")

    def test_missing_pattern_name_key_fails_in_any_language(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            lang_path = root / "src" / "main" / "resources" / "assets" / "chemical" / "lang" / "zh_cn.json"
            lang = json.loads(lang_path.read_text(encoding="utf-8"))
            lang.pop("chemical.multiblock.pattern.chemical:large_reactor")
            lang_path.write_text(json.dumps(lang, ensure_ascii=False, indent=2), encoding="utf-8")
            report = self.audit_with(root=root)
            self.assert_error(report, "missing pattern name key chemical.multiblock.pattern.chemical:large_reactor")

    def test_missing_diagnostic_key_fails_in_any_language(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            lang_path = root / "src" / "main" / "resources" / "assets" / "chemical" / "lang" / "ja_jp.json"
            lang = json.loads(lang_path.read_text(encoding="utf-8"))
            lang.pop("chemical.multiblock.diag.MISSING_BLOCK")
            lang_path.write_text(json.dumps(lang, ensure_ascii=False, indent=2), encoding="utf-8")
            report = self.audit_with(root=root)
            self.assert_error(report, "missing diagnostic key chemical.multiblock.diag.MISSING_BLOCK")

    def test_cli_writes_json_report_and_returns_zero(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            report_path = Path(temp) / "report.json"
            code = audit.main(["--root", str(self.root), "--json", str(report_path)])
            self.assertEqual(0, code)
            report = json.loads(report_path.read_text(encoding="utf-8"))
            self.assertTrue(report["ok"])
            self.assertEqual(2, report["counts"]["patterns"])

    def test_cli_returns_one_on_error(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            build_minimal_root(root)
            (root / "src" / "main" / "resources" / "data" / "chemical" / "recipes"
             / "multiblock_controller.json").unlink()
            self.assertEqual(1, audit.main(["--root", str(root)]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
