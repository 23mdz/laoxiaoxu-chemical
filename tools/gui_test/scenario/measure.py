#!/usr/bin/env python3
"""Turn the GUI-evidence screenshots into the measured acceptance numbers.

The inputs are:
  * evidence/line/world-state.json      exact saved block-entity state (region
                                        file reader, not a screenshot)
  * the /data get chat screenshots of the paired feed-tank / CSTR samples
    (masses transcribed verbatim from tools/gui_test/evidence/line/conversion/)
  * the /chemical stream screenshots (edge molar flows transcribed verbatim)

Every transcription names its source screenshot so the reader can check it.
Outputs: evidence/line/measurements.json (derived values + sources).

Usage:
    python tools/gui_test/scenario/measure.py \
        --evidence tools/gui_test/evidence/line
"""

import argparse
import json
import os

MOLAR = {
    "ethanol": 46.07,
    "acetic_acid": 60.05,
    "sulfuric_acid": 98.08,
    "ethyl_acetate": 88.11,
    "water": 18.02,
}

# Masses (g) read directly from the data get screenshots.
SAMPLES = [
    {
        "label": "t+10s",
        "feed_source": "conversion/c05-feed-tank-10s.png",
        "cstr_source": "conversion/c06-cstr-holdup-10s.png",
        "feed": {
            "ethanol": 1406.696733872252,
            "acetic_acid": 5913.188424617105,
            "sulfuric_acid": 361.474548019997,
            "ethyl_acetate": 215.4260535241598,
            "water": 54.62965032101602,
        },
        "cstr": {
            "ethanol": 104.76069645356219,
            "acetic_acid": 1668.5640998351535,
            "ethyl_acetate": 914.4262346624552,
            "water": 188.15602404118476,
            "sulfuric_acid": 135.18926299205413,
        },
    },
    {
        "label": "t+25s",
        "feed_source": "conversion/c08-feed-tank-25s.png",
        "cstr_source": "conversion/c09-cstr-holdup-25s.png",
        "feed": {
            "ethanol": 1126.9030989011521,
            "acetic_acid": 5547.978189688455,
            "sulfuric_acid": 359.7189792506465,
            "ethyl_acetate": 593.7838481241758,
            "water": 150.65953066319994,
        },
        "cstr": {
            "ethanol": 96.054338519412118,
            "acetic_acid": 1674.1022376244402,
            "ethyl_acetate": 908.0163761182965,
            "water": 191.11443560377162,
            "sulfuric_acid": 135.71180386639588,
        },
    },
    {
        "label": "t+40s",
        "feed_source": "conversion/c11-feed-tank-40s.png",
        "cstr_source": "conversion/c12-cstr-holdup-40s.png",
        "feed": {
            "ethanol": 904.8161103994831,
            "acetic_acid": 5249.88622655575,
            "sulfuric_acid": 357.3189051539188,
            "ethyl_acetate": 892.0573499936697,
            "water": 226.28056188261604,
        },
        "cstr": {
            "ethanol": 88.04126053369317,
            "acetic_acid": 1684.1048522370975,
            "ethyl_acetate": 895.1588648721731,
            "water": 193.693425218088,
            "sulfuric_acid": 136.7410145586888,
        },
    },
]

# Edge molar flows (mol/s) read from the /chemical stream screenshots.
# flash drum: vapour edge = up -> heat exchanger, liquid edge = west -> recycle pump.
SPLITS = [
    {
        "label": "main run, just after commit",
        "source": "34-stream-after-commit.png",
        "flash_pressure_pa": 5000,
        "pump_speed_rpm": 20,
        "vapour_mol_s": 0.2161,
        "liquid_mol_s": 0.8508,
    },
    {
        "label": "main run, about 15 s after commit",
        "source": "36-stream-20s.png",
        "flash_pressure_pa": 5000,
        "pump_speed_rpm": 20,
        "vapour_mol_s": 0.2063,
        "liquid_mol_s": 0.8720,
    },
    {
        "label": "main run, about 96 s after commit",
        "source": "43-stream-60s.png",
        "flash_pressure_pa": 5000,
        "pump_speed_rpm": 20,
        "vapour_mol_s": 0.1434,
        "liquid_mol_s": 0.9602,
    },
    {
        "label": "main run, after the GUI pump change to 50 RPM",
        "source": "55-stream-after-pump-change.png",
        "flash_pressure_pa": 5000,
        "pump_speed_rpm": 50,
        "vapour_mol_s": 0.1442,
        "liquid_mol_s": 2.9303,
    },
    {
        "label": "conversion check, about 40 s after commit",
        "source": "conversion/c14-stream-40s.png",
        "flash_pressure_pa": 5700,
        "pump_speed_rpm": 20,
        "vapour_mol_s": 0.0537,
        "liquid_mol_s": 1.0875,
    },
]


def mole_fraction_ethanol(masses):
    mol = {species: grams / MOLAR[species] for species, grams in masses.items()}
    total = sum(mol.values())
    return mol["ethanol"] / total, mol


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence", required=True, help="evidence/line directory")
    args = parser.parse_args()
    out_path = os.path.join(args.evidence, "measurements.json")

    samples = []
    for sample in SAMPLES:
        feed_x, feed_mol = mole_fraction_ethanol(sample["feed"])
        cstr_x, cstr_mol = mole_fraction_ethanol(sample["cstr"])
        samples.append({
            "label": sample["label"],
            "feed_tank_source": sample["feed_source"],
            "cstr_source": sample["cstr_source"],
            "feed_mole_fraction_ethanol": round(feed_x, 6),
            "cstr_mole_fraction_ethanol": round(cstr_x, 6),
            "feed_total_mol": round(sum(feed_mol.values()), 4),
            "cstr_total_mol": round(sum(cstr_mol.values()), 4),
            "single_pass_conversion": round(1.0 - cstr_x / feed_x, 4),
            "basis": "well-mixed CSTR outlet composition = holdup composition; "
                     "feed composition = feed tank composition",
        })

    splits = []
    for split in SPLITS:
        total = split["vapour_mol_s"] + split["liquid_mol_s"]
        splits.append({
            "label": split["label"],
            "source": split["source"],
            "flash_pressure_pa": split["flash_pressure_pa"],
            "pump_speed_rpm": split["pump_speed_rpm"],
            "vapour_mol_s": split["vapour_mol_s"],
            "liquid_mol_s": split["liquid_mol_s"],
            "vapour_fraction_beta": round(split["vapour_mol_s"] / total, 4),
        })

    world_state_path = os.path.join(args.evidence, "world-state.json")
    world_state = {}
    if os.path.exists(world_state_path):
        world_state = json.load(open(world_state_path, encoding="utf-8"))
    derived = world_state.get("derived", {})

    result = {
        "generated_by": "tools/gui_test/scenario/measure.py",
        "saved_world_state": world_state.get("derived"),
        "single_pass_samples": samples,
        "flash_splits": splits,
        "notes": [
            "single_pass_conversion = 1 - x(ethanol, CSTR holdup) / x(ethanol, feed tank); "
            "the CSTR is well mixed, so its outlet stream carries the holdup composition",
            "vapour_fraction_beta = vapour edge / (vapour + liquid edge) of the flash drum",
            "the saved_world_state values come from the region files, not from the screenshots",
        ],
        "key_lines": {
            "product_total_g": derived.get("product_total_g"),
            "product_purity_wt": derived.get("product_purity_wt"),
            "overall_conversion_xov": derived.get("overall_conversion_xov"),
            "selectivity": derived.get("selectivity"),
        },
    }
    open(out_path, "w", encoding="utf-8").write(json.dumps(result, indent=2, ensure_ascii=False) + "\n")
    print("wrote", out_path)
    print(json.dumps(result["key_lines"], indent=1))
    for sample in samples:
        print(sample["label"], "Xsp", sample["single_pass_conversion"])
    for split in splits:
        print(split["label"], "beta", split["vapour_fraction_beta"])


if __name__ == "__main__":
    main()
