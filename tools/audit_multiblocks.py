#!/usr/bin/env python3
"""V9 a.1 multiblock pattern / asset audit for the Chemical mod.

The V9 design (``design-docs/系统设计/V9-多方块设计.md`` 3.9) requires a static
gate for the multiblock content, independent of the game and Gradle:

* every ``data/<namespace>/multiblocks/*.json`` is valid JSON and follows
  schema 1: id == resource path, controller id, supported ``base_kind`` and
  ``maturity``, bounds (span <= 7 per axis, <= 343 cells, contains 0,0,0),
  one layer per y with rows of the exact x/z size, legend rules, exactly one
  controller cell at (0,0,0), 1-6 unique ports on unique faces, and the
  fixed/per_interior/per_shell_layer scaling rules;
* every ``chemical:*`` material used by a pattern is a registered block
  (blockstate file or ``BLOCKS.register`` in the Java sources);
* non-``chemical`` materials are listed in :data:`KNOWN_EXTERNAL_BLOCKS` or
  produce a warning (the audit cannot know other mods / vanilla registries);
* the controller block has its blockstate, item model, recipe, Java
  registration and every language key used by the controller menu/JEI page;
  every pattern has a name key in all shipped languages, every diagnostic code
  emitted by the multiblock Java sources has a ``chemical.multiblock.diag.*``
  key, and the en_us diagnostic key set is complete in every other language.

The Java parser (``MultiblockPatternJson``) is the runtime authority. This
script deliberately mirrors its rules and the JSON schema so a broken file is
caught before the game loads; it is stricter about unknown JSON properties
(the schema has ``additionalProperties: false``).

Exit codes
----------
0: every pattern and controller asset passes;
1: at least one hard error. Warnings alone do not fail the audit.

Usage
-----
    python tools/audit_multiblocks.py [--json report.json] [--root DIR]
    python tools/test_audit_multiblocks.py
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CONTROLLER_ID = "chemical:multiblock_controller"
CONTROLLER_BLOCK_ID = "multiblock_controller"
SCHEMA_VERSION = 1
MAX_AXIS_SPAN = 7
MAX_CELLS = 343
MAX_PORTS = 6
MAX_LEGEND_SYMBOLS = 64
MAX_PATTERN_ID_CHARS = 128
MAX_CAPACITY_ML = 1_000_000
MIN_CAPACITY_ML = 1
MAX_STAGE_COUNT = 100
MIN_STAGE_COUNT = 1
DEFAULT_STAGE_COUNT = 10
BASE_KINDS = {
    "cstr_reactor": {"capacity": 4_000, "stages": DEFAULT_STAGE_COUNT},
    "distillation_column": {"capacity": 6_000, "stages": DEFAULT_STAGE_COUNT},
}
MATURITIES = ("EXPERIMENTAL", "STABLE")
FACES = ("front", "back", "left", "right", "up", "down")
PORT_TYPES = ("LIQUID",)
DIRECTIONS = ("IN", "OUT")

_ID_RE = re.compile(r"^[a-z0-9_.-]+:[a-z0-9_./-]+$")
_PORT_NAME_RE = re.compile(r"^[a-z0-9_]{1,32}$")

#: Non-chemical blocks the audit accepts without a warning. Add a new external
#: material here only after confirming the block id exists in the target game.
KNOWN_EXTERNAL_BLOCKS = {
    "minecraft:iron_block",
    "minecraft:glass",
}

#: Every language file in the lang directory must contain these keys.
REQUIRED_LANG_KEYS = (
    "block.chemical.multiblock_controller",
    "chemical.multiblock.title",
    "chemical.multiblock.button.assemble",
    "chemical.multiblock.button.disassemble",
    "chemical.multiblock.button.select_next",
    "chemical.multiblock.button.validate",
    "chemical.multiblock.button.close",
    "chemical.multiblock.state.idle",
    "chemical.multiblock.state.formed",
    "chemical.multiblock.state.broken",
    "chemical.multiblock.state.unloaded",
    "chemical.multiblock.maturity.experimental",
    "chemical.multiblock.maturity.stable",
    "chemical.multiblock.face.front",
    "chemical.multiblock.face.back",
    "chemical.multiblock.face.left",
    "chemical.multiblock.face.right",
    "chemical.multiblock.face.up",
    "chemical.multiblock.face.down",
    "chemical.multiblock.direction.in",
    "chemical.multiblock.direction.out",
    "chemical.multiblock.port_type.liquid",
    "chemical.multiblock.ui.waiting",
    "chemical.multiblock.ui.state",
    "chemical.multiblock.ui.pattern",
    "chemical.multiblock.ui.no_pattern",
    "chemical.multiblock.ui.base_kind",
    "chemical.multiblock.ui.size",
    "chemical.multiblock.ui.capacity",
    "chemical.multiblock.ui.stages",
    "chemical.multiblock.ui.port",
    "chemical.multiblock.ui.no_ports",
    "chemical.multiblock.ui.no_diagnostics",
    "chemical.multiblock.ui.report_header",
    "chemical.multiblock.ui.report_more",
    "chemical.multiblock.ui.diag",
    "chemical.multiblock.ui.diag_at",
    "chemical.multiblock.ui.report_line",
    "chemical.multiblock.ui.severity.error",
    "chemical.multiblock.ui.severity.warning",
    "chemical.multiblock.ui.severity.info",
    "chemical.multiblock.ui.menu_hint",
    "chemical.jei.multiblocks",
)

DIAG_PREFIX = "chemical.multiblock.diag."


def _is_int(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _is_str(value) -> bool:
    return isinstance(value, str)


def _load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


# ------------------------------------------------------------------- blocks ----


def load_block_index(root: Path) -> set[str]:
    """``chemical:*`` block ids from blockstate files and ``BLOCKS.register``."""
    ids: set[str] = set()
    state_dir = root / "src" / "main" / "resources" / "assets" / "chemical" / "blockstates"
    if state_dir.is_dir():
        ids.update("chemical:" + path.stem for path in state_dir.glob("*.json"))
    java_dir = root / "src" / "main" / "java"
    if java_dir.is_dir():
        for path in java_dir.rglob("*.java"):
            text = path.read_text(encoding="utf-8", errors="replace")
            ids.update("chemical:" + name
                       for name in re.findall(r'BLOCKS\.register\(\s*"([a-z0-9_./-]+)"', text))
    return ids


def _controller_registered(java_dir: Path) -> bool:
    for path in java_dir.rglob("*.java"):
        text = path.read_text(encoding="utf-8", errors="replace")
        if re.search(r"MULTIBLOCK_CONTROLLER_BLOCK\s*=\s*BLOCKS\.register\s*\(", text):
            return True
    return False


def _extract_diag_codes(java_dir: Path) -> set[str]:
    """Diagnostic code literals emitted by the multiblock Java sources."""
    root = java_dir / "com" / "chemical"
    files = list((root / "core" / "multiblock").glob("*.java"))
    files += list((root / "apparatus" / "multiblock").glob("*.java"))
    files += [
        root / "blockentity" / "MultiblockControllerBlockEntity.java",
        root / "command" / "MultiblockCommands.java",
        root / "block" / "MultiblockControllerBlock.java",
    ]
    pattern = re.compile(r'(?:error|warning)\(\s*"([A-Z][A-Z0-9_]+)"')
    severity_pattern = re.compile(
        r'MultiblockDiagnostic\.Severity\.[A-Z]+,\s*"([A-Z][A-Z0-9_]+)"')
    codes: set[str] = set()
    for path in files:
        if not path.exists():
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        codes.update(pattern.findall(text))
        codes.update(severity_pattern.findall(text))
    return codes


# ---------------------------------------------------------------- pattern ----


def expected_id(relative_path: str) -> str:
    """``data/<ns>/multiblocks/<path>.json`` -> ``<ns>:<path>``."""
    parts = relative_path.replace("\\", "/").split("/")
    if len(parts) >= 4 and parts[0] == "data" and parts[2] == "multiblocks":
        name = "/".join(parts[3:])
        if name.endswith(".json"):
            name = name[:-5]
        return parts[1] + ":" + name
    return ""


class PatternResult:
    def __init__(self, rel_path: str):
        self.rel_path = rel_path
        self.id = ""
        self.base_kind = ""
        self.maturity = ""
        self.cells = 0
        self.interior = 0
        self.ports = 0
        self.materials: list[str] = []
        self.errors: list[str] = []
        self.warnings: list[str] = []

    def err(self, message: str) -> None:
        self.errors.append(f"{self.rel_path}: {message}")

    def warn(self, message: str) -> None:
        self.warnings.append(f"{self.rel_path}: {message}")

    def summary(self) -> dict:
        return {
            "path": self.rel_path,
            "id": self.id,
            "base_kind": self.base_kind,
            "maturity": self.maturity,
            "cells": self.cells,
            "interior": self.interior,
            "ports": self.ports,
            "materials": self.materials,
            "errors": self.errors,
            "warnings": self.warnings,
        }


def _validate_bounds(bounds, result: PatternResult):
    if not isinstance(bounds, dict):
        result.err("bounds must be an object with min and max")
        return None
    unknown = sorted(set(bounds) - {"min", "max"})
    if unknown:
        result.err(f"bounds has unknown propert(ies): {', '.join(unknown)}")
    lo, hi = bounds.get("min"), bounds.get("max")
    if not (isinstance(lo, list) and isinstance(hi, list) and len(lo) == 3 and len(hi) == 3
            and all(_is_int(v) for v in lo + hi)):
        result.err("bounds.min/bounds.max must each be three integers")
        return None
    span = [hi[i] - lo[i] + 1 for i in range(3)]
    if any(s < 1 for s in span):
        result.err("bounds.min must not exceed bounds.max on any axis")
        return None
    if any(s > MAX_AXIS_SPAN for s in span):
        result.err(f"each axis span must be <= {MAX_AXIS_SPAN} (got {span[0]}x{span[1]}x{span[2]})")
        return None
    cells = span[0] * span[1] * span[2]
    if cells > MAX_CELLS:
        result.err(f"structure has {cells} cells; the limit is {MAX_CELLS}")
        return None
    for i in range(3):
        if lo[i] > 0 or hi[i] < 0:
            result.err("bounds must contain the controller at (0,0,0)")
            return None
    return {"min": tuple(lo), "max": tuple(hi), "span": tuple(span), "cells": cells}


def _validate_legend(legend, result: PatternResult, blocks: set[str]):
    cells = {}
    if not isinstance(legend, dict) or not legend:
        result.err("legend must be a non-empty object of single characters")
        return cells
    if len(legend) > MAX_LEGEND_SYMBOLS:
        result.err(f"legend has {len(legend)} symbols; the limit is {MAX_LEGEND_SYMBOLS}")
    for symbol, rule in legend.items():
        if not _is_str(symbol) or len(symbol) != 1:
            result.err(f"legend key {symbol!r} must be exactly one character")
            continue
        if not isinstance(rule, dict):
            result.err(f"legend '{symbol}' must be an object")
            continue
        unknown = sorted(set(rule) - {"blocks", "air", "optional", "interior", "controller"})
        if unknown:
            result.err(f"legend '{symbol}' has unknown propert(ies): {', '.join(unknown)}")
        valid = True
        flags = {}
        for flag in ("air", "optional", "interior", "controller"):
            raw = rule.get(flag)
            if raw is not None and not isinstance(raw, bool):
                result.err(f"legend '{symbol}' field '{flag}' must be a boolean")
                valid = False
            flags[flag] = raw is True
        block_list: list[str] = []
        if "blocks" in rule:
            if not isinstance(rule["blocks"], list):
                result.err(f"legend '{symbol}' blocks must be an array")
                valid = False
            else:
                for block in rule["blocks"]:
                    if not _is_str(block) or not _ID_RE.match(block):
                        result.err(f"legend '{symbol}' has an invalid block id: {block!r}")
                        valid = False
                    elif block == "minecraft:air":
                        result.err(f"legend '{symbol}' must not list minecraft:air in blocks; "
                                   "use air/optional instead")
                        valid = False
                    else:
                        block_list.append(block)
        air, optional, interior, controller = (flags["air"], flags["optional"],
                                               flags["interior"], flags["controller"])
        kind = None
        if controller:
            if air or optional or interior or block_list:
                result.err(f"legend '{symbol}' combines controller with another rule")
                valid = False
            else:
                kind = "controller"
        elif interior:
            if not air or optional or block_list:
                result.err(f"legend '{symbol}' interior must be air:true, optional:false and have no blocks")
                valid = False
            else:
                kind = "interior"
        elif air:
            if optional or block_list:
                result.err(f"legend '{symbol}' air:true cannot be combined with optional or blocks")
                valid = False
            else:
                kind = "air"
        elif optional:
            if not block_list:
                result.err(f"legend '{symbol}' optional:true needs at least one allowed block")
                valid = False
            else:
                kind = "optional"
        elif block_list:
            kind = "blocks"
        else:
            result.err(f"legend '{symbol}' declares no rule "
                       "(use blocks, air, interior, optional or controller)")
            valid = False
        if valid and kind is not None:
            cells[symbol] = {"kind": kind, "blocks": block_list}
            for block in block_list:
                if block not in result.materials:
                    result.materials.append(block)
    return cells


def _validate_layers(layers, bounds, legend, result: PatternResult):
    """Returns the symbol grid or None; also records controller-cell errors."""
    if bounds is None:
        return None
    if not isinstance(layers, list):
        result.err("layers must be an array of {y, rows}")
        return None
    lo, hi = bounds["min"], bounds["max"]
    span_x, span_z = bounds["span"][0], bounds["span"][2]
    by_y = {}
    for layer in layers:
        if not isinstance(layer, dict):
            result.err("every layer must be an object")
            continue
        unknown = sorted(set(layer) - {"y", "rows"})
        if unknown:
            result.err(f"layer has unknown propert(ies): {', '.join(unknown)}")
        y = layer.get("y")
        if not _is_int(y):
            result.err("layer y must be an integer")
            continue
        if y < lo[1] or y > hi[1]:
            result.err(f"layer y={y} is outside bounds y={lo[1]}..{hi[1]}")
            continue
        if y in by_y:
            result.err(f"duplicate layer y={y}")
            continue
        rows = layer.get("rows")
        if not isinstance(rows, list):
            result.err(f"layer y={y} rows must be an array of strings")
            continue
        bad = False
        for row in rows:
            if not _is_str(row):
                result.err(f"layer y={y} has a non-string row")
                bad = True
        if bad:
            continue
        if len(rows) != span_z:
            result.err(f"layer y={y} has {len(rows)} rows; expected {span_z}")
            continue
        for index, row in enumerate(rows):
            if len(row) != span_x:
                result.err(f"layer y={y} row z={lo[2] + index} has {len(row)} columns; expected {span_x}")
                bad = True
        if bad:
            continue
        by_y[y] = rows
    for y in range(lo[1], hi[1] + 1):
        if y not in by_y:
            result.err(f"missing layer y={y}")
    if len(by_y) != (hi[1] - lo[1] + 1):
        return None
    grid = {}
    controller_cells = []
    for y in range(lo[1], hi[1] + 1):
        rows = by_y[y]
        if len(rows) != span_z:
            return None
        for z_index, row in enumerate(rows):
            if len(row) != span_x:
                return None
            for x_index, symbol in enumerate(row):
                if symbol not in legend:
                    result.err(f"cell x={lo[0] + x_index}, y={y}, z={lo[2] + z_index} "
                               f"uses unknown legend symbol '{symbol}'")
                    continue
                pos = (lo[0] + x_index, y, lo[2] + z_index)
                grid[pos] = symbol
                if legend[symbol]["kind"] == "controller":
                    controller_cells.append(pos)
    if len(controller_cells) != 1:
        result.err(f"pattern needs exactly one controller cell; found {len(controller_cells)}")
    elif controller_cells[0] != (0, 0, 0):
        result.err(f"controller cell must be at (0,0,0), found {controller_cells[0]}")
    return grid


def _validate_ports(ports, result: PatternResult) -> None:
    if not isinstance(ports, list):
        result.err("ports must be an array")
        return
    if len(ports) < 1 or len(ports) > MAX_PORTS:
        result.err(f"ports must declare 1..{MAX_PORTS} entries, found {len(ports)}")
    names: set[str] = set()
    faces: set[str] = set()
    for port in ports:
        if not isinstance(port, dict):
            result.err("every port must be an object")
            continue
        unknown = sorted(set(port) - {"name", "face", "type", "direction"})
        if unknown:
            result.err(f"port has unknown propert(ies): {', '.join(unknown)}")
        name = port.get("name")
        face = port.get("face")
        ptype = port.get("type")
        direction = port.get("direction")
        if not _is_str(name) or not _PORT_NAME_RE.match(name):
            result.err(f"port name must match [a-z0-9_]{{1,32}}, found {name!r}")
        elif name in names:
            result.err(f"duplicate port name '{name}'")
        else:
            names.add(name)
        if face not in FACES:
            result.err(f"port '{name}' face must be one of {FACES}, found {face!r}")
        elif face in faces:
            result.err(f"port '{name}' reuses face {face}; each face carries at most one port")
        else:
            faces.add(face)
        if ptype not in PORT_TYPES:
            result.err(f"port '{name}' type must be LIQUID, found {ptype!r}")
        if direction not in DIRECTIONS:
            result.err(f"port '{name}' direction must be IN or OUT, found {direction!r}")
    result.ports = len(ports)


def _validate_scaling(scaling, base_kind, result: PatternResult) -> None:
    if scaling is None:
        return
    if not isinstance(scaling, dict):
        result.err("scaling must be an object")
        return
    unknown = sorted(set(scaling) - {"capacity_ml", "stage_count"})
    if unknown:
        result.err(f"scaling has unknown propert(ies): {', '.join(unknown)}")
    if "capacity_ml" not in scaling and "stage_count" not in scaling:
        result.err("scaling must declare capacity_ml and/or stage_count")
        return
    if "capacity_ml" in scaling:
        spec = scaling["capacity_ml"]
        if not isinstance(spec, dict):
            result.err("capacity_ml must be an object with mode and value")
        else:
            mode = spec.get("mode")
            value = spec.get("value")
            if mode == "fixed":
                extra = sorted(set(spec) - {"mode", "value"})
                if extra:
                    result.err(f"capacity_ml fixed has unknown propert(ies): {', '.join(extra)}")
                if not _is_int(value) or not (MIN_CAPACITY_ML <= value <= MAX_CAPACITY_ML):
                    result.err(f"capacity_ml fixed value must be {MIN_CAPACITY_ML}..{MAX_CAPACITY_ML}, "
                               f"found {value!r}")
            elif mode == "per_interior":
                extra = sorted(set(spec) - {"mode", "value", "base", "min", "max"})
                if extra:
                    result.err(f"capacity_ml per_interior has unknown propert(ies): {', '.join(extra)}")
                if not _is_int(value) or not (0 <= value <= MAX_CAPACITY_ML):
                    result.err(f"capacity_ml per_interior value must be 0..{MAX_CAPACITY_ML}, "
                               f"found {value!r}")
                for key in ("base", "min", "max"):
                    if key in spec and (not _is_int(spec[key])
                                        or not (MIN_CAPACITY_ML <= spec[key] <= MAX_CAPACITY_ML)):
                        result.err(f"capacity_ml per_interior {key} must be "
                                   f"{MIN_CAPACITY_ML}..{MAX_CAPACITY_ML}, found {spec[key]!r}")
                if _is_int(spec.get("min", MIN_CAPACITY_ML)) and _is_int(spec.get("max", MAX_CAPACITY_ML)) \
                        and spec.get("min", MIN_CAPACITY_ML) > spec.get("max", MAX_CAPACITY_ML):
                    result.err("capacity_ml per_interior min must not exceed max")
            else:
                result.err(f"capacity_ml.mode must be 'fixed' or 'per_interior', found {mode!r}")
    if "stage_count" in scaling:
        spec = scaling["stage_count"]
        if not isinstance(spec, dict):
            result.err("stage_count must be an object with mode and value")
        else:
            mode = spec.get("mode")
            value = spec.get("value")
            if mode == "fixed":
                extra = sorted(set(spec) - {"mode", "value"})
                if extra:
                    result.err(f"stage_count fixed has unknown propert(ies): {', '.join(extra)}")
                if not _is_int(value) or not (MIN_STAGE_COUNT <= value <= MAX_STAGE_COUNT):
                    result.err(f"stage_count fixed value must be {MIN_STAGE_COUNT}..{MAX_STAGE_COUNT}, "
                               f"found {value!r}")
            elif mode == "per_shell_layer":
                extra = sorted(set(spec) - {"mode", "value", "base", "min", "max"})
                if extra:
                    result.err(f"stage_count per_shell_layer has unknown propert(ies): {', '.join(extra)}")
                if not _is_int(value) or not (0 <= value <= MAX_STAGE_COUNT):
                    result.err(f"stage_count per_shell_layer value must be 0..{MAX_STAGE_COUNT}, "
                               f"found {value!r}")
                for key in ("base", "min", "max"):
                    if key in spec and (not _is_int(spec[key])
                                        or not (MIN_STAGE_COUNT <= spec[key] <= MAX_STAGE_COUNT)):
                        result.err(f"stage_count per_shell_layer {key} must be "
                                   f"{MIN_STAGE_COUNT}..{MAX_STAGE_COUNT}, found {spec[key]!r}")
                low = spec.get("min", MIN_STAGE_COUNT)
                high = spec.get("max", MAX_STAGE_COUNT)
                if _is_int(low) and _is_int(high) and low > high:
                    result.err("stage_count per_shell_layer min must not exceed max")
            else:
                result.err(f"stage_count.mode must be 'fixed' or 'per_shell_layer', found {mode!r}")
        if base_kind != "distillation_column":
            result.err("stage_count is only supported for base_kind distillation_column")


def parse_pattern(relative_path: str, text: str, blocks: set[str],
                  known_external: set[str] | None = None) -> PatternResult:
    """Validate one pattern document (mirrors ``MultiblockPatternJson.parse``)."""
    result = PatternResult(relative_path)
    external = KNOWN_EXTERNAL_BLOCKS if known_external is None else known_external
    expected = expected_id(relative_path)
    if not expected:
        result.err("pattern path must be data/<namespace>/multiblocks/<path>.json")
        return result
    if not _ID_RE.match(expected) or len(expected) > MAX_PATTERN_ID_CHARS:
        result.err(f"pattern resource id {expected!r} is not a valid id")
    try:
        doc = json.loads(text)
    except (json.JSONDecodeError, TypeError) as exc:
        result.err(f"invalid JSON: {exc}")
        return result
    if not isinstance(doc, dict):
        result.err("top-level JSON value must be an object")
        return result
    schema = doc.get("schema")
    if not _is_int(schema) or schema != SCHEMA_VERSION:
        result.err(f"schema {schema!r} is not supported; expected {SCHEMA_VERSION}")
        return result
    unknown = sorted(set(doc) - {
        "schema", "id", "controller", "base_kind", "maturity", "bounds",
        "layers", "legend", "ports", "scaling"})
    if unknown:
        result.err(f"unknown top-level propert(ies): {', '.join(unknown)}")

    pattern_id = doc.get("id")
    if not _is_str(pattern_id) or pattern_id != expected:
        result.err(f"id must be {expected} (the resource path), found {pattern_id!r}")
    elif len(pattern_id) > MAX_PATTERN_ID_CHARS:
        result.err(f"id is longer than {MAX_PATTERN_ID_CHARS} characters")
    result.id = pattern_id if _is_str(pattern_id) else ""

    controller = doc.get("controller")
    if controller != CONTROLLER_ID:
        result.err(f"controller must be {CONTROLLER_ID}, found {controller!r}")

    base_kind = doc.get("base_kind")
    if base_kind not in BASE_KINDS:
        result.err(f"base_kind must be one of {sorted(BASE_KINDS)}, found {base_kind!r}")
        base_kind = ""
    result.base_kind = base_kind

    maturity = doc.get("maturity")
    if maturity not in MATURITIES:
        result.err(f"maturity must be EXPERIMENTAL or STABLE, found {maturity!r}")
    else:
        result.maturity = maturity

    legend_cells = _validate_legend(doc.get("legend"), result, blocks)
    bounds = _validate_bounds(doc.get("bounds"), result)
    grid = None
    if bounds is not None:
        grid = _validate_layers(doc.get("layers"), bounds, legend_cells, result)
        result.cells = bounds["cells"]
    # count interior cells only when the grid validated
    if grid:
        result.interior = sum(1 for symbol in grid.values()
                              if legend_cells.get(symbol, {}).get("kind") == "interior")
    _validate_ports(doc.get("ports"), result)
    _validate_scaling(doc.get("scaling"), base_kind, result)

    for material in result.materials:
        namespace, _, path = material.partition(":")
        if namespace == "chemical":
            if material not in blocks:
                result.err(f"material {material} is not a registered chemical block "
                           "(no blockstate and no BLOCKS.register)")
        elif material not in external:
            result.warn(f"material {material} is not a chemical block and is not in "
                        "KNOWN_EXTERNAL_BLOCKS; the audit cannot verify it")
    return result


# ------------------------------------------------------------------- audit ----


def _lang_files(resources: Path) -> dict[str, dict]:
    result = {}
    lang_dir = resources / "assets" / "chemical" / "lang"
    if not lang_dir.is_dir():
        return result
    for path in sorted(lang_dir.glob("*.json")):
        try:
            data = _load_json(path)
        except (OSError, json.JSONDecodeError):
            data = None
        if isinstance(data, dict):
            result[path.stem] = data
    return result


def audit(root: Path = ROOT, patterns_override: dict[str, str] | None = None) -> dict:
    root = Path(root)
    resources = root / "src" / "main" / "resources"
    java_dir = root / "src" / "main" / "java"
    errors: list[str] = []
    warnings: list[str] = []

    pattern_files: dict[str, str] = {}
    data_dir = resources / "data"
    if data_dir.is_dir():
        for namespace_dir in sorted(data_dir.iterdir()):
            pattern_dir = namespace_dir / "multiblocks"
            if not pattern_dir.is_dir():
                continue
            for path in sorted(pattern_dir.rglob("*.json")):
                rel = path.relative_to(resources).as_posix()
                pattern_files[rel] = path.read_text(encoding="utf-8")
    if patterns_override:
        for rel, text in patterns_override.items():
            rel = rel.replace("\\", "/")
            if not rel.startswith("data/") and not rel.startswith("src/"):
                rel = "data/chemical/multiblocks/" + rel
            pattern_files[rel] = text
    if not pattern_files:
        errors.append("no multiblock pattern found under data/<namespace>/multiblocks")

    blocks = load_block_index(root)
    results: list[PatternResult] = []
    for rel in sorted(pattern_files):
        result = parse_pattern(rel, pattern_files[rel], blocks)
        results.append(result)
        errors.extend(result.errors)
        warnings.extend(result.warnings)
        if result.id and result.id in [r.id for r in results[:-1]]:
            errors.append(f"{rel}: duplicate pattern id {result.id}")

    # --------- controller assets ---------
    blockstate = resources / "assets" / "chemical" / "blockstates" / f"{CONTROLLER_BLOCK_ID}.json"
    model = resources / "assets" / "chemical" / "models" / "item" / f"{CONTROLLER_BLOCK_ID}.json"
    recipe = resources / "data" / "chemical" / "recipes" / f"{CONTROLLER_BLOCK_ID}.json"
    if not blockstate.is_file():
        errors.append(f"missing controller blockstate: {blockstate.relative_to(root).as_posix()}")
    else:
        try:
            _load_json(blockstate)
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"invalid controller blockstate JSON: {exc}")
    if not model.is_file():
        errors.append(f"missing controller item model: {model.relative_to(root).as_posix()}")
    else:
        try:
            _load_json(model)
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"invalid controller item model JSON: {exc}")
    if CONTROLLER_ID not in blocks:
        errors.append(f"controller block {CONTROLLER_ID} is not registered "
                      "(no blockstate and no BLOCKS.register)")
    if not _controller_registered(java_dir):
        errors.append("ChemicalRegistries does not register MULTIBLOCK_CONTROLLER_BLOCK via BLOCKS.register")
    if not recipe.is_file():
        errors.append(f"missing controller recipe: {recipe.relative_to(root).as_posix()}")
    else:
        try:
            recipe_doc = _load_json(recipe)
            result_item = recipe_doc.get("result", {})
            if isinstance(result_item, dict):
                result_item = result_item.get("item")
            if result_item != CONTROLLER_ID:
                errors.append(f"controller recipe result must be {CONTROLLER_ID}, found {result_item!r}")
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"invalid controller recipe JSON: {exc}")

    # --------- language keys ---------
    languages = _lang_files(resources)
    expected_languages = {"en_us", "zh_cn"}
    if not languages:
        errors.append("no language files found under assets/chemical/lang")
    for language, data in sorted(languages.items()):
        for key in REQUIRED_LANG_KEYS:
            if not _is_str(data.get(key)) or not data.get(key, "").strip():
                errors.append(f"language {language}: missing or empty key {key}")
    for language in sorted(expected_languages - set(languages)):
        errors.append(f"missing required language file: {language}.json")
    for result in results:
        if not result.id:
            continue
        name_key = f"chemical.multiblock.pattern.{result.id}"
        for language, data in sorted(languages.items()):
            if not _is_str(data.get(name_key)) or not data.get(name_key, "").strip():
                errors.append(f"language {language}: missing pattern name key {name_key}")
    diag_codes = _extract_diag_codes(java_dir)
    for code in sorted(diag_codes):
        key = DIAG_PREFIX + code
        for language, data in sorted(languages.items()):
            if not _is_str(data.get(key)) or not data.get(key, "").strip():
                errors.append(f"language {language}: missing diagnostic key {key}")
    en_us = languages.get("en_us", {})
    for key in sorted(k for k in en_us if k.startswith(DIAG_PREFIX)):
        for language, data in sorted(languages.items()):
            if not _is_str(data.get(key)) or not data.get(key, "").strip():
                errors.append(f"language {language}: missing diagnostic key {key} (present in en_us)")

    report = {
        "ok": not errors,
        "patterns": [result.summary() for result in results],
        "errors": errors,
        "warnings": warnings,
        "counts": {
            "patterns": len(results),
            "cells": sum(result.cells for result in results),
            "ports": sum(result.ports for result in results),
            "languages": len(languages),
            "diagnostic_codes": len(diag_codes),
            "errors": len(errors),
            "warnings": len(warnings),
        },
    }
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Audit V9 multiblock patterns and controller assets")
    parser.add_argument("--json", dest="json_path", help="write the report as JSON")
    parser.add_argument("--root", dest="root", help="repository root (default: this checkout)")
    args = parser.parse_args(argv)
    report = audit(Path(args.root) if args.root else ROOT)
    print("MULTIBLOCK AUDIT")
    print(f"  patterns={report['counts']['patterns']} "
          f"cells={report['counts']['cells']} ports={report['counts']['ports']} "
          f"languages={report['counts']['languages']} "
          f"diagnostic_codes={report['counts']['diagnostic_codes']}")
    for pattern in report["patterns"]:
        print(f"  pattern {pattern['id'] or pattern['path']}: "
              f"{pattern['base_kind'] or '-'} {pattern['maturity'] or '-'} "
              f"cells={pattern['cells']} interior={pattern['interior']} ports={pattern['ports']}")
    for error in report["errors"]:
        print(f"  ERROR {error}")
    for warning in report["warnings"]:
        print(f"  WARN {warning}")
    print(f"  warnings={report['counts']['warnings']}")
    print("RESULT: OK" if report["ok"] else f"RESULT: FAIL ({len(report['errors'])} error(s))")
    if args.json_path:
        Path(args.json_path).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
