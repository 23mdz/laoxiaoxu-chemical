#!/usr/bin/env python3
"""Check Chemical translation files against the en_us baseline.

What is checked
---------------
* key completeness: every key in en_us.json should exist in each lang file;
  coverage below --min (default 0.95) fails. en_us.json is also the runtime
  fallback: keys that are missing from a translation are simply shown in
  English by Minecraft, so a missing key is a quality bug, not a crash.
* extra keys (keys not in en_us.json) are reported, but are warnings only.
* empty values ("" or whitespace only) and non-string values fail.
* duplicate JSON keys are reported and fail (the last duplicate would silently
  win while the earlier value disappears).
* placeholder errors fail. Placeholders are parsed as Java Formatter tokens:
  %s, %1$s, %d, %.1f, %n, %tY, %%, optional argument index, flags
  ( - # + 0 , ( < ), width and precision.  Anything else, including the bare
  percent in prose such as "20%," or "0 %.", is literal text and is ignored.
  (The space flag is also treated as literal text, because prose such as
  "20%, chemical burns" would otherwise look like a format token.)
  Default mode checks that every argument position uses the same conversion
  family (string/integer/float/...).  --strict-placeholders additionally
  requires the exact conversion letter and precision, and still allows a
  translation to reorder arguments when it uses positional indexes
  (%1$s ... %2$s).  %% and %n are escapes, not arguments.

Usage
-----
    python tools/check_lang.py
    python tools/check_lang.py --min 0.95 --strict-placeholders
    python tools/check_lang.py --min 0.95 --strict-placeholders \
        --require-complete en_us,zh_cn
    python tools/check_lang.py --json

Exit codes: 0 = all checked languages pass, 1 = at least one fails,
2 = usage / baseline problem.
"""

from __future__ import annotations

import argparse
import json
import math
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_LANG_DIR = ROOT / "src" / "main" / "resources" / "assets" / "chemical" / "lang"
BASE_LANG = "en_us"
SHOW_LIMIT = 20

# Java Formatter date/time suffixes (Formatter docs, section "Date/Time").
DATE_SUFFIX_CHARS = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc"

# The conversion characters we accept.  "n" (line separator) is handled
# separately; "%" is only accepted as the "%%" escape above.  The space flag is
# deliberately absent so prose like "20%, chemical" is not mistaken for a
# format specifier.
FORMAT_TOKEN_RE = re.compile(
    r"%(?:"
    r"(?P<escape>%)"
    r"|(?:(?P<index>[1-9]\d*)\$)?"
    r"(?P<flags>[-#+0,(<]*)"
    r"(?P<width>\d*)"
    r"(?:\.(?P<precision>\d+))?"
    r"(?P<conversion>[bBhHsScCdoxXeEfgGaAn]|[tT][" + DATE_SUFFIX_CHARS + r"])"
    r")"
)


def load_language(path: Path):
    """Load one lang file and collect duplicate JSON keys (recursively)."""
    duplicates = []

    def hook(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                duplicates.append(key)
            result[key] = value
        return result

    data = json.loads(path.read_text(encoding="utf-8-sig"), object_pairs_hook=hook)
    if not isinstance(data, dict):
        raise ValueError("top-level JSON value is not an object")
    return data, duplicates


def classify_value(value):
    """Return 'invalid', 'empty' or None for a translation value."""
    if not isinstance(value, str):
        return "invalid"
    if not value.strip():
        return "empty"
    return None


def conversion_family(conversion: str) -> str:
    if conversion in "sS":
        return "string"
    if conversion in "bB":
        return "boolean"
    if conversion in "hH":
        return "hash"
    if conversion in "cC":
        return "char"
    if conversion in "doxX":
        return "integer"
    if conversion in "eEfgGaA":
        return "float"
    if conversion in "tT":
        return "date"
    return "other"


def parse_placeholders(text: str):
    """Parse Java format tokens; return (tokens, parse_errors).

    Argument indexes follow java.util.Formatter: explicit N$ references are
    1-based, the ordinary index increments only for implicit specifiers, and
    %< reuses the previous argument.  %% and %n do not consume arguments.
    """
    tokens = []
    parse_errors = []
    ordinal = 0
    last_index = None

    for match in FORMAT_TOKEN_RE.finditer(text):
        raw = match.group(0)
        if match.group("escape"):
            tokens.append({"kind": "percent", "raw": raw})
            continue
        conversion = match.group("conversion")
        if conversion == "n":
            tokens.append({"kind": "newline", "raw": raw})
            continue

        flags = match.group("flags") or ""
        if match.group("index"):
            index = int(match.group("index"))
        elif "<" in flags:
            if last_index is None:
                parse_errors.append(
                    "relative placeholder %s has no previous argument" % raw
                )
                index = None
            else:
                index = last_index
        else:
            ordinal += 1
            index = ordinal

        if index is not None:
            last_index = index
        tokens.append(
            {
                "kind": "arg",
                "raw": raw,
                "index": index,
                "conversion": conversion,
                "precision": match.group("precision"),
            }
        )

    return tokens, parse_errors


def placeholder_signature(tokens, strict: bool):
    """Return a Counter describing the argument placeholders."""
    args = [t for t in tokens if t["kind"] == "arg" and t["index"] is not None]
    if strict:
        return Counter(
            (t["index"], t["conversion"], t["precision"] or "") for t in args
        )
    return Counter((t["index"], conversion_family(t["conversion"])) for t in args)


def describe_signature(signature, strict: bool) -> str:
    labels = []
    for key, count in signature.items():
        if strict:
            index, conversion, precision = key
            label = "arg#%d=%s" % (index, conversion)
            if precision:
                label += ".%s" % precision
        else:
            index, family = key
            label = "arg#%d=%s" % (index, family)
        if count > 1:
            label += "x%d" % count
        labels.append(label)
    return ", ".join(sorted(labels)) if labels else "none"


def make_report(name: str, path: Path, data, duplicates, base_name: str,
                base_data, base_keys, base_tokens, min_coverage: float,
                require_complete, strict: bool):
    """Build the report dict for one language file."""
    report = {
        "lang": name,
        "path": str(path),
        "base": name == base_name,
        "required_complete": name in require_complete,
        "load_error": None,
        "keys": 0,
        "present": 0,
        "coverage": 0.0,
        "coverage_percent": 0.0,
        "threshold": 1.0,
        "missing": [],
        "missing_count": 0,
        "extra": [],
        "extra_count": 0,
        "empty": [],
        "empty_count": 0,
        "invalid": [],
        "invalid_count": 0,
        "duplicates": sorted(set(duplicates)),
        "duplicate_count": len(set(duplicates)),
        "placeholder_errors": [],
        "placeholder_error_count": 0,
        "ok": False,
        "failure_reasons": [],
    }

    total = len(base_keys)
    data_keys = set(data)
    present = len(base_keys & data_keys)
    threshold = 1.0 if (name == base_name or name in require_complete) else min_coverage
    coverage = present / total if total else 1.0
    required_count = total if threshold >= 1.0 else int(
        math.ceil(threshold * total - 1e-9)
    )
    required_count = max(0, min(total, required_count))

    missing = sorted(base_keys - data_keys)
    extra = sorted(data_keys - base_keys)
    empty = sorted(k for k, v in data.items() if classify_value(v) == "empty")
    invalid = sorted(k for k, v in data.items() if classify_value(v) == "invalid")

    placeholder_errors = []
    if name == base_name:
        for key in sorted(base_keys):
            _tokens, errors = base_tokens[key]
            if errors:
                placeholder_errors.append(
                    {
                        "key": key,
                        "detail": "base format error: " + "; ".join(errors),
                        "base_value": data.get(key),
                        "value": data.get(key),
                    }
                )
    else:
        for key in sorted(base_keys & data_keys):
            base_value = base_data[key]
            value = data[key]
            if classify_value(base_value) or classify_value(value):
                continue
            base_tokens_for_key, base_errors = base_tokens[key]
            tokens, errors = parse_placeholders(value)
            details = []
            if base_errors:
                details.append("base format error: " + "; ".join(base_errors))
            if errors:
                details.append("format error: " + "; ".join(errors))
            base_sig = placeholder_signature(base_tokens_for_key, strict)
            value_sig = placeholder_signature(tokens, strict)
            if base_sig != value_sig:
                details.append(
                    "placeholder mismatch (expected [%s], got [%s])"
                    % (describe_signature(base_sig, strict),
                       describe_signature(value_sig, strict))
                )
            if details:
                placeholder_errors.append(
                    {
                        "key": key,
                        "detail": "; ".join(details),
                        "base_value": base_value,
                        "value": value,
                    }
                )

    reasons = []
    if present < required_count:
        reasons.append(
            "coverage %.2f%% < required %.2f%%"
            % (coverage * 100.0, threshold * 100.0)
        )
    if empty:
        reasons.append("%d empty value(s)" % len(empty))
    if invalid:
        reasons.append("%d non-string value(s)" % len(invalid))
    if report["duplicate_count"]:
        reasons.append("%d duplicate key(s)" % report["duplicate_count"])
    if placeholder_errors:
        reasons.append("%d placeholder error(s)" % len(placeholder_errors))

    report.update(
        {
            "keys": len(data),
            "present": present,
            "coverage": coverage,
            "coverage_percent": round(coverage * 100.0, 2),
            "threshold": threshold,
            "missing": missing,
            "missing_count": len(missing),
            "extra": extra,
            "extra_count": len(extra),
            "empty": empty,
            "empty_count": len(empty),
            "invalid": invalid,
            "invalid_count": len(invalid),
            "placeholder_errors": placeholder_errors,
            "placeholder_error_count": len(placeholder_errors),
            "ok": not reasons,
            "failure_reasons": reasons,
        }
    )
    return report


def failed_load_report(name: str, path: Path, error: str, base_name: str,
                       require_complete, threshold: float):
    return {
        "lang": name,
        "path": str(path),
        "base": name == base_name,
        "required_complete": name in require_complete,
        "load_error": error,
        "keys": 0,
        "present": 0,
        "coverage": 0.0,
        "coverage_percent": 0.0,
        "threshold": threshold,
        "missing": [],
        "missing_count": 0,
        "extra": [],
        "extra_count": 0,
        "empty": [],
        "empty_count": 0,
        "invalid": [],
        "invalid_count": 0,
        "duplicates": [],
        "duplicate_count": 0,
        "placeholder_errors": [],
        "placeholder_error_count": 0,
        "ok": False,
        "failure_reasons": ["load error: " + error],
    }


def show_list(label: str, items):
    shown = items[:SHOW_LIMIT]
    print("  %s (%d total, first %d): %s" % (label, len(items), len(shown), ", ".join(shown)))


def emit_human(payload):
    languages = payload["languages"]
    print(
        "lang-check: base=%s (%d keys); min=%.2f; strict-placeholders=%s; "
        "require-complete=%s"
        % (
            payload["base"],
            payload["base_keys"],
            payload["min"],
            "on" if payload["strict_placeholders"] else "off",
            ",".join(payload["require_complete"]) or "none",
        )
    )
    for lang in languages:
        label = ""
        if lang["base"]:
            label = " (base)"
        elif lang["required_complete"]:
            label = " (required-complete)"
        if lang["load_error"] is not None:
            print("%s%s: load error: %s -> FAIL" % (lang["lang"], label, lang["load_error"]))
            continue
        status = "OK" if lang["ok"] else "FAIL"
        line = (
            "%s%s: keys=%d/%d coverage=%.2f%% missing=%d extra=%d empty=%d "
            "invalid=%d duplicate=%d placeholder_errors=%d -> %s"
            % (
                lang["lang"],
                label,
                lang["present"],
                payload["base_keys"],
                lang["coverage"] * 100.0,
                lang["missing_count"],
                lang["extra_count"],
                lang["empty_count"],
                lang["invalid_count"],
                lang["duplicate_count"],
                lang["placeholder_error_count"],
                status,
            )
        )
        if not lang["ok"]:
            line += " (" + "; ".join(lang["failure_reasons"]) + ")"
        print(line)

        if lang["missing_count"]:
            show_list("missing", lang["missing"])
        if lang["extra_count"]:
            show_list("extra", lang["extra"])
        if lang["empty_count"]:
            show_list("empty", lang["empty"])
        if lang["invalid_count"]:
            show_list("invalid", lang["invalid"])
        if lang["duplicate_count"]:
            show_list("duplicates", lang["duplicates"])
        if lang["placeholder_error_count"]:
            print(
                "  placeholder errors (%d total):"
                % lang["placeholder_error_count"]
            )
            for error in lang["placeholder_errors"][:SHOW_LIMIT]:
                print("    %s: %s" % (error["key"], error["detail"]))

    for missing in payload["missing_required_languages"]:
        print("required language file missing: %s.json" % missing)

    if payload["ok"]:
        print(
            "RESULT: OK (%d language(s) checked; missing keys fall back to en_us "
            "at runtime)" % len(languages)
        )
    else:
        failed = sum(1 for lang in languages if not lang["ok"])
        extra = ""
        if payload["missing_required_languages"]:
            extra = ", %d required file(s) missing" % len(
                payload["missing_required_languages"]
            )
        print(
            "RESULT: FAIL (%d language(s) checked, %d failed%s; missing keys fall "
            "back to en_us at runtime)"
            % (len(languages), failed, extra)
        )


def build_payload(args, lang_dir: Path, base_name: str, base_keys, reports,
                  required, missing_required):
    failed = sum(1 for r in reports if not r["ok"])
    ok = failed == 0 and not missing_required
    return {
        "lang_dir": str(lang_dir),
        "base": base_name,
        "base_keys": len(base_keys),
        "min": args.min,
        "strict_placeholders": args.strict_placeholders,
        "require_complete": required,
        "ok": ok,
        "languages": reports,
        "missing_required_languages": missing_required,
        "notes": [
            "Missing keys fall back to en_us at runtime; this check reports "
            "them (and fails below --min) so translations do not silently "
            "stay English.",
            "%% and %n are not arguments; %% is a literal percent sign.",
            "Human output lists at most the first %d missing keys; --json "
            "contains the full lists." % SHOW_LIMIT,
        ],
    }


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Check translation key completeness and Java placeholder parity "
            "against en_us.json. Missing keys fall back to en_us at runtime."
        )
    )
    parser.add_argument(
        "--lang-dir",
        default=str(DEFAULT_LANG_DIR),
        help="directory containing <locale>.json files (default: %(default)s)",
    )
    parser.add_argument(
        "--base",
        default=BASE_LANG,
        help="baseline language code (default: %(default)s)",
    )
    parser.add_argument(
        "--min",
        type=float,
        default=0.95,
        help="minimum key coverage for languages that are not required-complete "
        "(default: %(default)s)",
    )
    parser.add_argument(
        "--strict-placeholders",
        action="store_true",
        help="require the same conversion letter and precision per argument "
        "position (argument reordering via positional indexes is allowed)",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="print a machine-readable JSON report instead of text",
    )
    parser.add_argument(
        "--require-complete",
        default="",
        help="comma-separated language codes that must have 100%% coverage "
        "(e.g. en_us,zh_cn)",
    )
    args = parser.parse_args(argv)

    if not 0.0 <= args.min <= 1.0:
        parser.error("--min must be between 0 and 1")

    lang_dir = Path(args.lang_dir)
    if not lang_dir.is_dir():
        print("check_lang: language directory not found: %s" % lang_dir, file=sys.stderr)
        return 2

    required = [part.strip() for part in args.require_complete.split(",") if part.strip()]

    base_path = lang_dir / (args.base + ".json")
    if not base_path.is_file():
        print("check_lang: baseline file not found: %s" % base_path, file=sys.stderr)
        return 2

    try:
        base_data, base_dups = load_language(base_path)
    except (OSError, ValueError) as exc:
        print("check_lang: cannot read baseline %s: %s" % (base_path, exc), file=sys.stderr)
        return 2
    if not base_data:
        print("check_lang: baseline has no keys: %s" % base_path, file=sys.stderr)
        return 2

    base_keys = set(base_data)

    def parse_base_value(value):
        if not isinstance(value, str):
            return [], ["non-string value"]
        return parse_placeholders(value)

    base_tokens = {key: parse_base_value(base_data[key]) for key in base_keys}

    paths = sorted(lang_dir.glob("*.json"))
    seen = set()
    reports = []
    for path in paths:
        name = path.stem
        seen.add(name)
        if name == args.base:
            data, dups = base_data, base_dups
        else:
            try:
                data, dups = load_language(path)
            except (OSError, ValueError) as exc:
                threshold = (
                    1.0 if (name == args.base or name in required) else args.min
                )
                reports.append(
                    failed_load_report(
                        name, path, str(exc), args.base, required, threshold
                    )
                )
                continue
        reports.append(
            make_report(
                name,
                path,
                data,
                dups,
                args.base,
                base_data,
                base_keys,
                base_tokens,
                args.min,
                required,
                args.strict_placeholders,
            )
        )

    missing_required = [name for name in required if name not in seen]
    payload = build_payload(
        args,
        lang_dir,
        args.base,
        base_keys,
        reports,
        required,
        missing_required,
    )

    if args.json:
        print(json.dumps(payload, ensure_ascii=True, indent=2))
    else:
        emit_human(payload)

    return 0 if payload["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
