#!/usr/bin/env python3
"""V18 product-economy audit for the Chemical mod.

This gate checks the hand-authored demand table against the shipped recipe
graph.  It is intentionally read-only: no Minecraft, no Gradle and no network
are needed.

What is checked
---------------
* every recipe-produced product from ``audit_product_uses.py`` plus the
  ``polymer_insulation_block`` building product has exactly one relation
  entry, and no extra entries exist;
* each product carries exactly two of the six demand classes and one or two of
  the five content categories; every category has at least two products;
* the declared recipe consumers are **exactly** the recipe graph consumers
  (tags resolved), each product has at least two consumers or one declared
  world effect, and the declared world-effect text matches the legacy
  ``WORLD_EFFECTS`` table;
* each product has non-empty who / frequency / motivation fields, valid
  frequency patterns and a mandatory recycling statement;
* the three (or more) recycling routes reference real recipes, every edge's
  ``from`` item is an ingredient and its ``to`` item is a result, the route
  participants agree with the product ``recycling.routes`` lists, every
  ``recyclable`` product participates in a route, and at least one route is a
  closed material loop;
* malformed or missing data is an error (exit 1), never a skipped entry.

Usage
-----
    python tools/audit_product_economy.py [--relations PATH] [--json PATH]

Exit code
---------
0 when there are no errors, 1 otherwise.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import Counter
from pathlib import Path

TOOLS = Path(__file__).resolve().parent
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))

import audit_product_uses as legacy  # noqa: E402  (same tools directory)

ROOT = TOOLS.parent
RELATIONS = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "economy" / "product_relations.json"

#: The six demand classes from the V18 plan, in display order.
CLASSES = (
    "construction",
    "consumable",
    "efficiency",
    "intermediate",
    "recyclable",
    "long_term",
)

#: The five content categories from V18-02 / stage-plan row 4.3.
CATEGORIES = (
    "material",
    "polymer",
    "agrochemical",
    "energy",
    "consumable",
)

#: Product frequency vocabulary. A product may carry several patterns.
FREQUENCY_PATTERNS = (
    "per_use",
    "per_machine",
    "per_batch",
    "per_recycling_cycle",
    "continuous",
)

#: Consumption patterns that make a ``consumable`` product truthful.
CONSUMABLE_PATTERNS = {"per_use", "per_batch", "continuous"}

ROUTE_KINDS = {"closed_material_loop", "material_recovery", "energy_recovery"}

MIN_CONSUMERS = 2
MIN_CATEGORY_PRODUCTS = 2
MIN_ROUTES = 3

#: The legacy audit excludes block items because placing a block is its own use.
#: The insulation block is still a crafted product with real machine consumers,
#: so V18 adds it to the economy universe explicitly.
EXTRA_PRODUCTS = ("polymer_insulation_block",)


class AuditError(Exception):
    """A fatal input error (for example unreadable JSON)."""


def _read_json(path: Path) -> object:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise AuditError(f"cannot read {path}: {exc}") from exc


def _is_nonempty_str(value: object) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _list_of_unique_strings(value: object) -> bool:
    return (
        isinstance(value, list)
        and all(isinstance(item, str) and item for item in value)
        and len(value) == len(set(value))
    )


def _recipe_consumes(recipe: dict, product: str, tags: dict[str, dict]) -> bool:
    """True when a recipe consumes ``chemical:<product>`` directly or via a tag."""
    wanted = f"chemical:{product}"
    for entry in legacy._ingredient_entries(recipe):
        if entry.get("item") == wanted:
            return True
        tag = entry.get("tag")
        if isinstance(tag, str) and product in legacy._tag_members(tag, tags):
            return True
    return False


def _recipe_produces(recipe: dict, product: str) -> bool:
    wanted = f"chemical:{product}"
    for entry in legacy._result_entries(recipe):
        if entry.get("item") == wanted:
            return True
    result = recipe.get("result")
    if isinstance(result, str):
        return result == wanted
    if isinstance(result, list):
        return any(isinstance(entry, str) and entry == wanted for entry in result)
    return False


def _has_cycle(edges: list[tuple[str, str]], start: str) -> bool:
    """True when a directed cycle reaches ``start`` again."""
    pending = [target for source, target in edges if source == start]
    seen: set[str] = set()
    while pending:
        node = pending.pop()
        if node == start:
            return True
        if node in seen:
            continue
        seen.add(node)
        pending.extend(target for source, target in edges if source == node)
    return False


def _load_graph() -> dict:
    """Load the legacy product/use graph used as the independent evidence."""
    legacy_report = legacy.audit()
    recipes = legacy.load_recipes()
    tags = legacy.load_item_tags()
    producers, consumers = legacy.build_use_graph(recipes, tags)
    records = {
        record["item"]: record
        for record in legacy_report["products"] + legacy_report["candidates"]
    }
    universe = set(records)
    universe.update(EXTRA_PRODUCTS)
    return {
        "legacy_report": legacy_report,
        "recipes": recipes,
        "tags": tags,
        "producers": producers,
        "consumers": consumers,
        "records": records,
        "universe": sorted(universe),
    }


def _validate_metadata(doc: dict, errors: list[str]) -> None:
    if doc.get("schema") != 1:
        errors.append("root.schema must be 1")
    if doc.get("kind") != "product_relations":
        errors.append("root.kind must be 'product_relations'")
    if doc.get("status") != "ESTIMATED":
        errors.append("root.status must be 'ESTIMATED'")
    for field in ("source", "scope"):
        if not _is_nonempty_str(doc.get(field)):
            errors.append(f"root.{field} must be a non-empty string")
    source = doc.get("source")
    if _is_nonempty_str(source) and "ESTIMATED" not in source:
        errors.append("root.source must state that the table is ESTIMATED")

    for key, allowed in (("classes", CLASSES), ("categories", CATEGORIES)):
        entries = doc.get(key)
        if not isinstance(entries, list):
            errors.append(f"root.{key} must be a list")
            continue
        ids = [entry.get("id") for entry in entries if isinstance(entry, dict)]
        if len(ids) != len(allowed) or set(ids) != set(allowed):
            errors.append(
                f"root.{key} must declare exactly {sorted(allowed)}, got {ids}"
            )
        for index, entry in enumerate(entries):
            if not isinstance(entry, dict):
                errors.append(f"root.{key}[{index}] must be an object")
                continue
            if not _is_nonempty_str(entry.get("label_zh")):
                errors.append(f"root.{key}[{index}].label_zh is required")
            if not _is_nonempty_str(entry.get("description")):
                errors.append(f"root.{key}[{index}].description is required")


def _validate_product(
    product: object,
    index: int,
    graph: dict,
    route_map: dict[str, dict],
    errors: list[str],
) -> tuple[str | None, set[str]]:
    """Validate one product, returning (id, declared route ids)."""
    where = f"products[{index}]"
    if not isinstance(product, dict):
        errors.append(f"{where} must be an object")
        return None, set()
    pid = product.get("id")
    if not _is_nonempty_str(pid):
        errors.append(f"{where}.id must be a non-empty string")
        return None, set()
    where = f"product '{pid}'"
    if product.get("item") != f"chemical:{pid}":
        errors.append(f"{where}: item must be 'chemical:{pid}'")
    if product.get("status") != "ESTIMATED":
        errors.append(f"{where}: status must be 'ESTIMATED'")
    if pid not in graph["universe"]:
        errors.append(
            f"{where}: not a recipe-produced product in the legacy product set"
        )

    categories = product.get("categories")
    if not _list_of_unique_strings(categories) or not categories:
        errors.append(f"{where}: categories must be a non-empty unique list")
    else:
        unknown = sorted(set(categories) - set(CATEGORIES))
        if unknown:
            errors.append(f"{where}: unknown categories {unknown}")

    classes = product.get("classes")
    if not _list_of_unique_strings(classes) or len(classes) != 2:
        errors.append(f"{where}: classes must contain exactly two unique class ids")
        class_set: set[str] = set()
    else:
        class_set = set(classes)
        unknown = sorted(class_set - set(CLASSES))
        if unknown:
            errors.append(f"{where}: unknown classes {unknown}")

    use = product.get("use")
    if not isinstance(use, dict):
        errors.append(f"{where}: use must be an object")
        use = {}
    declared_consumers = use.get("recipe_consumers")
    if not _list_of_unique_strings(declared_consumers):
        errors.append(f"{where}: use.recipe_consumers must be a unique string list")
        declared_consumers = []
    declared_effect = use.get("world_effect")
    if declared_effect is not None and not _is_nonempty_str(declared_effect):
        errors.append(f"{where}: use.world_effect must be a string or null")
        declared_effect = None

    actual_consumers = set(graph["consumers"].get(pid, set()))
    declared_consumer_set = set(declared_consumers)
    if declared_consumer_set != actual_consumers:
        errors.append(
            f"{where}: use.recipe_consumers differs from the recipe graph "
            f"(missing={sorted(actual_consumers - declared_consumer_set)}, "
            f"extra={sorted(declared_consumer_set - actual_consumers)})"
        )
    expected_effect = legacy.WORLD_EFFECTS.get(pid)
    if declared_effect != expected_effect:
        errors.append(
            f"{where}: use.world_effect must match the implemented effect "
            f"{expected_effect!r}, got {declared_effect!r}"
        )
    if declared_effect is None and len(declared_consumer_set) < MIN_CONSUMERS:
        errors.append(
            f"{where}: single-use product ({len(declared_consumer_set)} consumer(s), "
            f"no world effect); needs >= {MIN_CONSUMERS} consumers or one world effect"
        )
    if not graph["producers"].get(pid):
        errors.append(f"{where}: has no producer recipe")

    demand = product.get("demand")
    if not isinstance(demand, dict):
        errors.append(f"{where}: demand must be an object")
        demand = {}
    for field in ("who", "motivation"):
        if not _is_nonempty_str(demand.get(field)):
            errors.append(f"{where}: demand.{field} must be non-empty")
    frequency = demand.get("frequency")
    patterns: list[str] = []
    if not isinstance(frequency, dict):
        errors.append(f"{where}: demand.frequency must be an object")
    else:
        patterns_value = frequency.get("patterns")
        if not _list_of_unique_strings(patterns_value) or not patterns_value:
            errors.append(f"{where}: demand.frequency.patterns must be a non-empty unique list")
        else:
            patterns = list(patterns_value)
            unknown = sorted(set(patterns) - set(FREQUENCY_PATTERNS))
            if unknown:
                errors.append(f"{where}: unknown frequency patterns {unknown}")
        if not _is_nonempty_str(frequency.get("detail")):
            errors.append(f"{where}: demand.frequency.detail must be non-empty")
    if "consumable" in class_set and patterns and not (set(patterns) & CONSUMABLE_PATTERNS):
        errors.append(
            f"{where}: class consumable needs a per_use/per_batch/continuous frequency"
        )

    recycling = product.get("recycling")
    if not isinstance(recycling, dict):
        errors.append(f"{where}: recycling must be an object")
        recycling = {}
    declared_routes = recycling.get("routes")
    if not _list_of_unique_strings(declared_routes):
        errors.append(f"{where}: recycling.routes must be a unique string list")
        declared_routes = []
    declared_route_set = set(declared_routes)
    disposition = recycling.get("disposition")
    if disposition is not None and not _is_nonempty_str(disposition):
        errors.append(f"{where}: recycling.disposition must be a string or null")
        disposition = None
    unknown_routes = sorted(declared_route_set - set(route_map))
    if unknown_routes:
        errors.append(f"{where}: unknown recycling routes {unknown_routes}")
    if "recyclable" in class_set and not declared_route_set:
        errors.append(f"{where}: class recyclable needs at least one route")
    if "recyclable" not in class_set and declared_route_set:
        errors.append(f"{where}: recycling.routes requires the recyclable class")
    if "recyclable" not in class_set and not _is_nonempty_str(disposition):
        errors.append(
            f"{where}: non-recyclable product needs a non-empty recycling.disposition"
        )
    return pid, declared_route_set


def _validate_routes(
    routes: object,
    graph: dict,
    declared_routes_by_product: dict[str, set[str]],
    errors: list[str],
) -> list[dict]:
    if not isinstance(routes, list):
        errors.append("root.recycling_routes must be a list")
        return []
    if len(routes) < MIN_ROUTES:
        errors.append(f"root.recycling_routes needs >= {MIN_ROUTES} routes, got {len(routes)}")

    route_map: dict[str, dict] = {}
    for index, route in enumerate(routes):
        where = f"recycling_routes[{index}]"
        if not isinstance(route, dict):
            errors.append(f"{where} must be an object")
            continue
        rid = route.get("id")
        if not _is_nonempty_str(rid):
            errors.append(f"{where}.id must be a non-empty string")
            continue
        where = f"route '{rid}'"
        if rid in route_map:
            errors.append(f"{where}: duplicate route id")
            continue
        route_map[rid] = route
        if route.get("status") != "ESTIMATED":
            errors.append(f"{where}: status must be 'ESTIMATED'")
        for field in ("label_en", "label_zh", "note"):
            if not _is_nonempty_str(route.get(field)):
                errors.append(f"{where}.{field} must be non-empty")
        if route.get("kind") not in ROUTE_KINDS:
            errors.append(f"{where}: kind must be one of {sorted(ROUTE_KINDS)}")
        sources = route.get("source_products")
        returns = route.get("returns_to")
        edges = route.get("edges")
        if not _list_of_unique_strings(sources) or not sources:
            errors.append(f"{where}: source_products must be a non-empty unique list")
            sources = []
        if not _list_of_unique_strings(returns) or not returns:
            errors.append(f"{where}: returns_to must be a non-empty unique list")
            returns = []
        for field, values in (("source_products", sources), ("returns_to", returns)):
            unknown = sorted(set(values) - set(graph["universe"]))
            if unknown:
                errors.append(f"{where}: {field} contains unknown products {unknown}")
        if not isinstance(edges, list) or not edges:
            errors.append(f"{where}: edges must be a non-empty list")
            edges = []
        parsed_edges: list[tuple[str, str]] = []
        for edge_index, edge in enumerate(edges):
            edge_where = f"{where}.edges[{edge_index}]"
            if not isinstance(edge, dict):
                errors.append(f"{edge_where} must be an object")
                continue
            recipe_id = edge.get("recipe")
            source = edge.get("from")
            target = edge.get("to")
            if not (_is_nonempty_str(recipe_id) and _is_nonempty_str(source)
                    and _is_nonempty_str(target)):
                errors.append(f"{edge_where}: recipe/from/to must be non-empty strings")
                continue
            if source not in graph["universe"] or target not in graph["universe"]:
                errors.append(f"{edge_where}: unknown product endpoint(s) {source} -> {target}")
            recipe = graph["recipes"].get(recipe_id)
            if recipe is None:
                errors.append(f"{edge_where}: recipe '{recipe_id}' does not exist")
                continue
            if not _recipe_consumes(recipe, source, graph["tags"]):
                errors.append(f"{edge_where}: recipe '{recipe_id}' does not consume {source}")
            if not _recipe_produces(recipe, target):
                errors.append(f"{edge_where}: recipe '{recipe_id}' does not produce {target}")
            parsed_edges.append((source, target))
        if route.get("kind") == "closed_material_loop":
            closed = set(sources) & set(returns)
            if not closed:
                errors.append(
                    f"{where}: a closed_material_loop needs a returns_to product that is also a source"
                )
            if not any(_has_cycle(parsed_edges, start) for start in closed):
                errors.append(
                    f"{where}: no directed recipe cycle returns to a source product {sorted(closed)}"
                )
    if not any(route.get("kind") == "closed_material_loop" for route in route_map.values()):
        errors.append("root.recycling_routes must include at least one closed_material_loop")

    # A product's route list must exactly cover the routes in which it occurs
    # as a source, a recovery product, or an edge endpoint.
    expected: dict[str, set[str]] = {product: set() for product in graph["universe"]}
    for rid, route in route_map.items():
        participants: set[str] = set()
        sources = route.get("source_products") if isinstance(route.get("source_products"), list) else []
        returns = route.get("returns_to") if isinstance(route.get("returns_to"), list) else []
        participants.update(item for item in sources + returns if isinstance(item, str))
        for edge in route.get("edges", []) if isinstance(route.get("edges"), list) else []:
            if isinstance(edge, dict):
                for key in ("from", "to"):
                    value = edge.get(key)
                    if isinstance(value, str):
                        participants.add(value)
        for product in participants:
            if product in expected:
                expected[product].add(rid)
    for product, declared in declared_routes_by_product.items():
        wanted = expected.get(product, set())
        if declared != wanted:
            errors.append(
                f"product '{product}': recycling.routes must be {sorted(wanted)}, "
                f"got {sorted(declared)}"
            )
    return list(route_map.values())


def audit(relations_path: Path = RELATIONS) -> dict:
    data = _read_json(relations_path)
    errors: list[str] = []
    warnings: list[str] = []
    if not isinstance(data, dict):
        raise AuditError(f"root of {relations_path} must be a JSON object")

    graph = _load_graph()
    _validate_metadata(data, errors)

    products = data.get("products")
    if not isinstance(products, list):
        errors.append("root.products must be a list")
        products = []
    route_map = {
        route.get("id"): route
        for route in (data.get("recycling_routes") or [])
        if isinstance(route, dict) and _is_nonempty_str(route.get("id"))
    }
    product_ids: list[str] = []
    declared_routes_by_product: dict[str, set[str]] = {}
    for index, product in enumerate(products):
        pid, declared_routes = _validate_product(product, index, graph, route_map, errors)
        if pid is None:
            continue
        product_ids.append(pid)
        declared_routes_by_product[pid] = declared_routes

    duplicates = sorted(pid for pid, count in Counter(product_ids).items() if count > 1)
    if duplicates:
        errors.append(f"duplicate product ids: {duplicates}")
    relation_set = set(product_ids)
    universe_set = set(graph["universe"])
    missing = sorted(universe_set - relation_set)
    extra = sorted(relation_set - universe_set)
    if missing:
        errors.append(f"products missing from product_relations.json: {missing}")
    if extra:
        errors.append(f"product_relations.json has entries outside the product universe: {extra}")

    category_counts = Counter(
        category
        for product in products
        if isinstance(product, dict)
        for category in (product.get("categories") or [])
    )
    for category in CATEGORIES:
        if category_counts.get(category, 0) < MIN_CATEGORY_PRODUCTS:
            errors.append(
                f"category '{category}' needs >= {MIN_CATEGORY_PRODUCTS} products, "
                f"got {category_counts.get(category, 0)}"
            )
    class_counts = Counter(
        cls
        for product in products
        if isinstance(product, dict)
        for cls in (product.get("classes") or [])
    )
    for cls in CLASSES:
        if class_counts.get(cls, 0) < 1:
            errors.append(f"class '{cls}' is not used by any product")

    routes = _validate_routes(
        data.get("recycling_routes"), graph, declared_routes_by_product, errors
    )

    if not graph["legacy_report"]["ok"]:
        candidates = [entry["item"] for entry in graph["legacy_report"]["candidates"]]
        errors.append(
            "legacy product-use audit still reports single-use candidates: " + ", ".join(candidates)
        )

    return {
        "ok": not errors,
        "errors": errors,
        "warnings": warnings,
        "counts": {
            "products": len(product_ids),
            "categories": len(category_counts),
            "classes": len(class_counts),
            "recycling_routes": len(routes),
        },
        "category_counts": dict(sorted(category_counts.items())),
        "class_counts": dict(sorted(class_counts.items())),
        "routes": [
            {
                "id": route.get("id"),
                "kind": route.get("kind"),
                "source_products": route.get("source_products"),
                "returns_to": route.get("returns_to"),
                "edges": len(route.get("edges", [])),
            }
            for route in routes
        ],
        "products": [
            {
                "id": product.get("id"),
                "classes": product.get("classes"),
                "categories": product.get("categories"),
                "consumers": (product.get("use") or {}).get("recipe_consumers"),
                "world_effect": (product.get("use") or {}).get("world_effect"),
                "recycling": (product.get("recycling") or {}).get("routes"),
            }
            for product in products
            if isinstance(product, dict)
        ],
    }


def print_report(report: dict) -> None:
    counts = report["counts"]
    print("Product-economy audit (V18 gate)")
    print(
        "  rule: exactly 2 demand classes + 5 categories (>=2 products each) + use/demand/recycling"
    )
    print(
        "  products={products} classes={classes} categories={categories} recycling_routes={recycling_routes}".format(
            **counts
        )
    )
    print("  category counts: " + ", ".join(
        f"{key}={value}" for key, value in report["category_counts"].items()
    ))
    print("  class counts: " + ", ".join(
        f"{key}={value}" for key, value in report["class_counts"].items()
    ))
    print()
    print("RECYCLING ROUTES")
    for route in report["routes"]:
        print(
            f"  {route['id']} ({route['kind']}): {route['source_products']} -> "
            f"{route['returns_to']} ({route['edges']} edge(s))"
        )
    print()
    print("PRODUCTS")
    for product in report["products"]:
        consumers = product["consumers"] or []
        effect = product["world_effect"]
        if effect:
            use = f"world_effect={effect}"
        else:
            use = f"consumers={len(consumers)} ({', '.join(consumers)})"
        routes = product["recycling"] or []
        print(
            f"  {product['id']}: classes={product['classes']} categories={product['categories']} "
            f"| {use} | recycling={routes}"
        )
    if report["warnings"]:
        print()
        print("WARNINGS")
        for warning in report["warnings"]:
            print("  ~", warning)
    if report["errors"]:
        print()
        print("ERRORS")
        for error in report["errors"]:
            print("  -", error)
        print()
        print(f"RESULT: FAIL -- {len(report['errors'])} error(s), exit 1")
    else:
        print()
        print("RESULT: OK -- 0 errors, exit 0")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--relations",
        metavar="PATH",
        default=str(RELATIONS),
        help="product relation JSON (default: shipped data/chemical/economy/product_relations.json)",
    )
    parser.add_argument("--json", metavar="PATH", help="write the report as JSON to PATH")
    args = parser.parse_args(argv)

    try:
        report = audit(Path(args.relations))
    except AuditError as exc:
        print(f"audit: {exc}", file=sys.stderr)
        return 1
    print_report(report)
    if args.json:
        try:
            Path(args.json).write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        except OSError as exc:
            print(f"audit: cannot write {args.json}: {exc}", file=sys.stderr)
            return 1
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
