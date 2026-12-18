#!/usr/bin/env python3
"""Self-tests for tools/check_lang.py (temporary directories only).

Run: python tools/test_check_lang.py
"""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CHECKER = Path(__file__).resolve().with_name("check_lang.py")


def numbered_base(count, prefix="chemical.test.k"):
    return {("%s%02d" % (prefix, i)): "Value %d" % i for i in range(count)}


class CheckLangTest(unittest.TestCase):
    def run_files(self, files, args=()):
        with tempfile.TemporaryDirectory(prefix="chemical-lang-test-") as tmp:
            directory = Path(tmp)
            for name, data in files.items():
                (directory / (name + ".json")).write_text(
                    json.dumps(data, ensure_ascii=False, indent=2),
                    encoding="utf-8",
                )
            return self._run_checker(directory, args)

    def run_raw(self, raw_files, args=()):
        with tempfile.TemporaryDirectory(prefix="chemical-lang-test-") as tmp:
            directory = Path(tmp)
            for name, text in raw_files.items():
                if not isinstance(text, str):
                    text = json.dumps(text, ensure_ascii=False, indent=2)
                (directory / (name + ".json")).write_text(text, encoding="utf-8")
            return self._run_checker(directory, args)

    def _run_checker(self, directory, args):
        command = [
            sys.executable,
            str(CHECKER),
            "--lang-dir",
            str(directory),
        ] + list(args)
        env = dict(os.environ, PYTHONIOENCODING="utf-8")
        return subprocess.run(
            command,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            env=env,
        )

    def test_complete_translation_passes(self):
        base = {
            "chemical.msg.ph": "pH %s",
            "chemical.msg.temp": "Temperature: %.1f C",
            "chemical.msg.count": "%d items",
            "chemical.msg.mix": "%1$s (%2$s)",
            "chemical.msg.purity": "Purity %s%%",
            "chemical.msg.press": "Pressed %1$s g of %2$s into one block (%3$s mL, %4$s kPa)",
        }
        translated = {
            "chemical.msg.ph": "pH %s",
            "chemical.msg.temp": "Temperatur: %.1f C",
            "chemical.msg.count": "%d Stueck",
            "chemical.msg.mix": "%1$s (%2$s)",
            "chemical.msg.purity": "Reinheit %s%%",
            "chemical.msg.press": "%1$s g von %2$s zu einem Block (%3$s mL, %4$s kPa)",
        }
        proc = self.run_files(
            {"en_us": base, "de_de": translated},
            ["--min", "0.95", "--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("de_de: keys=6/6 coverage=100.00%", proc.stdout)
        self.assertIn("RESULT: OK", proc.stdout)
        self.assertIn("fall back to en_us", proc.stdout)

    def test_only_base_language_passes(self):
        proc = self.run_files(
            {"en_us": {"chemical.test.a": "Plain text"}},
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("1 language(s) checked", proc.stdout)

    def test_missing_keys_below_threshold_fails(self):
        base = numbered_base(20)
        target = {key: base[key] for key in sorted(base)[:18]}
        proc = self.run_files(
            {"en_us": base, "fr_fr": target},
            ["--min", "0.95", "--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("coverage=90.00%", proc.stdout)
        self.assertIn("missing=2", proc.stdout)
        self.assertIn("-> FAIL", proc.stdout)
        self.assertIn("RESULT: FAIL", proc.stdout)
        self.assertIn("chemical.test.k18", proc.stdout)
        self.assertIn("chemical.test.k19", proc.stdout)

    def test_missing_keys_at_threshold_passes(self):
        base = numbered_base(20)
        target = {key: base[key] for key in sorted(base)[:19]}
        proc = self.run_files(
            {"en_us": base, "fr_fr": target},
            ["--min", "0.95"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("missing=1", proc.stdout)
        self.assertIn("coverage=95.00%", proc.stdout)

    def test_default_min_is_95_percent(self):
        base = numbered_base(20)
        at_threshold = {key: base[key] for key in sorted(base)[:19]}
        below = {key: base[key] for key in sorted(base)[:18]}
        proc = self.run_files({"en_us": base, "fr_fr": at_threshold})
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        proc = self.run_files({"en_us": base, "fr_fr": below})
        self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)

    def test_missing_list_is_capped_at_twenty(self):
        base = numbered_base(25)
        proc = self.run_files({"en_us": base, "fr_fr": {}}, ["--min", "0.95"])
        self.assertEqual(proc.returncode, 1)
        self.assertIn("missing (25 total, first 20)", proc.stdout)
        self.assertIn("chemical.test.k00", proc.stdout)
        self.assertIn("chemical.test.k19", proc.stdout)
        for index in range(20, 25):
            self.assertNotIn("chemical.test.k%02d" % index, proc.stdout)

    def test_placeholder_type_mismatch_fails(self):
        proc = self.run_files(
            {
                "en_us": {"chemical.msg.ph": "pH %s"},
                "fr_fr": {"chemical.msg.ph": "pH %d"},
            },
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("placeholder_errors=1", proc.stdout)
        self.assertIn("placeholder mismatch", proc.stdout)

    def test_placeholder_removed_fails(self):
        proc = self.run_files(
            {
                "en_us": {"chemical.msg.hello": "Hello %s"},
                "fr_fr": {"chemical.msg.hello": "Bonjour"},
            },
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("placeholder_errors=1", proc.stdout)

    def test_strict_placeholders_checks_precision(self):
        files = {
            "en_us": {"chemical.msg.temp": "Temperature: %.1f C"},
            "fr_fr": {"chemical.msg.temp": "Temperature: %.2f C"},
        }
        loose = self.run_files(files)
        self.assertEqual(loose.returncode, 0, loose.stdout + loose.stderr)
        strict = self.run_files(files, ["--strict-placeholders"])
        self.assertEqual(strict.returncode, 1, strict.stdout + strict.stderr)
        self.assertIn("placeholder_errors=1", strict.stdout)
        self.assertIn("placeholder mismatch", strict.stdout)

    def test_literal_percent_is_not_a_placeholder(self):
        base = {
            "chemical.guide.page.5.1.line.2": (
                "Blade wounds infect about 20%, chemical burns about 10%; "
                "a disinfectant prevents it."
            ),
            "chemical.guide.page.3.2.adv.3": (
                "Faults: sensor missing, non-finite or out of range -> "
                "safe output 0 %."
            ),
            "chemical.guide.percent.trailing": "Reach 50%",
        }
        translated = {
            "chemical.guide.page.5.1.line.2": (
                "Les blessures infectent environ 20%, les brulures 10%; "
                "un desinfectant le prevented."
            ),
            "chemical.guide.page.3.2.adv.3": (
                "Defauts: capteur absent ou hors limites -> sortie 0 %."
            ),
            "chemical.guide.percent.trailing": "Atteindre 50%",
        }
        proc = self.run_files(
            {"en_us": base, "fr_fr": translated},
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("placeholder_errors=0", proc.stdout)

    def test_percent_percent_escape(self):
        base = {
            "chemical.msg.purity": "Purity %s%%",
            "chemical.msg.progress": "Progress: %s%% (%s/%s ticks)",
            "chemical.msg.full": "100%% pure",
        }
        translated = {
            "chemical.msg.purity": "Reinheit %s%%",
            "chemical.msg.progress": "Fortschritt: %s%% (%s/%s ticks)",
            "chemical.msg.full": "100%% rein",
        }
        proc = self.run_files(
            {"en_us": base, "de_de": translated},
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("placeholder_errors=0", proc.stdout)

    def test_positional_reorder_is_valid(self):
        base = {
            "chemical.compactor.msg.ok": (
                "Pressed %1$s g of %2$s into one block (%3$s mL, %4$s kPa)"
            ),
            "chemical.test.mixed": "%s of %d",
        }
        translated = {
            "chemical.compactor.msg.ok": "In %3$s mL: %2$s, %1$s g (%4$s kPa)",
            "chemical.test.mixed": "%2$d de %1$s",
        }
        proc = self.run_files(
            {"en_us": base, "fr_fr": translated},
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)

    def test_implicit_reorder_with_different_types_fails(self):
        proc = self.run_files(
            {
                "en_us": {"chemical.test.mixed": "x %s y %d"},
                "fr_fr": {"chemical.test.mixed": "y %d x %s"},
            },
            ["--strict-placeholders"],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("placeholder_errors=1", proc.stdout)

    def test_extra_key_reported_but_not_fatal(self):
        base = {"chemical.test.a": "A", "chemical.test.b": "B"}
        target = {
            "chemical.test.a": "A",
            "chemical.test.b": "B",
            "chemical.test.extra": "Extra",
        }
        proc = self.run_files({"en_us": base, "fr_fr": target})
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("extra=1", proc.stdout)
        self.assertIn("chemical.test.extra", proc.stdout)

    def test_empty_value_fails(self):
        base = {
            "chemical.test.a": "Alpha",
            "chemical.test.b": "Beta",
            "chemical.test.c": "Gamma",
        }
        target = {
            "chemical.test.a": "",
            "chemical.test.b": "   ",
            "chemical.test.c": "Gamma",
        }
        proc = self.run_files({"en_us": base, "fr_fr": target})
        self.assertEqual(proc.returncode, 1)
        self.assertIn("empty=2", proc.stdout)
        self.assertIn("2 empty value(s)", proc.stdout)

    def test_require_complete_enforces_100_percent(self):
        base = numbered_base(20)
        target = {key: base[key] for key in sorted(base)[:19]}
        loose = self.run_files(
            {"en_us": base, "zh_cn": target},
            ["--min", "0.95"],
        )
        self.assertEqual(loose.returncode, 0, loose.stdout + loose.stderr)
        strict = self.run_files(
            {"en_us": base, "zh_cn": target},
            ["--min", "0.95", "--require-complete", "en_us,zh_cn"],
        )
        self.assertEqual(strict.returncode, 1, strict.stdout + strict.stderr)
        self.assertIn("zh_cn (required-complete)", strict.stdout)
        self.assertIn("coverage 95.00% < required 100.00%", strict.stdout)

    def test_required_language_file_missing_fails(self):
        proc = self.run_files(
            {"en_us": {"chemical.test.a": "A"}},
            ["--require-complete", "en_us,zh_cn"],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("required language file missing: zh_cn.json", proc.stdout)

    def test_json_report(self):
        proc = self.run_files(
            {
                "en_us": {
                    "chemical.test.a": "x %s",
                    "chemical.test.b": "plain",
                },
                "fr_fr": {
                    "chemical.test.a": "x %d",
                    "chemical.test.b": "plain",
                },
            },
            ["--strict-placeholders", "--json"],
        )
        self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
        payload = json.loads(proc.stdout)
        self.assertFalse(payload["ok"])
        self.assertEqual(payload["base"], "en_us")
        self.assertTrue(payload["strict_placeholders"])
        languages = {entry["lang"]: entry for entry in payload["languages"]}
        self.assertTrue(languages["en_us"]["ok"])
        target = languages["fr_fr"]
        self.assertFalse(target["ok"])
        self.assertEqual(target["missing_count"], 0)
        self.assertEqual(target["placeholder_error_count"], 1)
        self.assertEqual(target["placeholder_errors"][0]["key"], "chemical.test.a")
        self.assertTrue(any("fall back to en_us" in note for note in payload["notes"]))

    def test_duplicate_keys_fail(self):
        proc = self.run_raw(
            {
                "en_us": (
                    '{"chemical.test.a": "A", "chemical.test.a": "B", '
                    '"chemical.test.b": "C"}'
                ),
                "fr_fr": {"chemical.test.a": "A", "chemical.test.b": "C"},
            }
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("duplicate=1", proc.stdout)

    def test_invalid_json_fails(self):
        proc = self.run_raw(
            {
                "en_us": '{"chemical.test.a": "A"}',
                "fr_fr": "{not json",
            }
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("load error", proc.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)
