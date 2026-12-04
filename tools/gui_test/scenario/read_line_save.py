#!/usr/bin/env python3
"""Read the saved P3.4-C line block entities straight out of the Anvil region
files and write the final plant state as JSON.

This is the independent, non-screenshot check of what the save actually holds
after the GUI run: container contents/temperature, device settings, pump speed.
It exists so the acceptance report never has to transcribe numbers from a
screenshot; screenshots remain the GUI evidence, the JSON is the saved world
state.

Usage:
    python tools/gui_test/scenario/read_line_save.py \
        --save "D:\\hmcl\\.minecraft\\versions\\ch-test\\saves\\p3-gui-line" \
        --out  tools/gui_test/evidence/line/world-state.json
"""

import argparse
import json
import os
import struct
import zlib

TAG_END, TAG_BYTE, TAG_SHORT, TAG_INT, TAG_LONG = 0, 1, 2, 3, 4
TAG_FLOAT, TAG_DOUBLE, TAG_BYTE_ARRAY, TAG_STRING = 5, 6, 7, 8
TAG_LIST, TAG_COMPOUND, TAG_INT_ARRAY, TAG_LONG_ARRAY = 9, 10, 11, 12


class Reader:
    def __init__(self, data, pos=0):
        self.data = data
        self.pos = pos

    def u1(self):
        value = self.data[self.pos]
        self.pos += 1
        return value

    def i1(self):
        value = self.data[self.pos]
        self.pos += 1
        return value - 256 if value >= 128 else value

    def u2(self):
        value = struct.unpack_from(">H", self.data, self.pos)[0]
        self.pos += 2
        return value

    def i4(self):
        value = struct.unpack_from(">i", self.data, self.pos)[0]
        self.pos += 4
        return value

    def i8(self):
        value = struct.unpack_from(">q", self.data, self.pos)[0]
        self.pos += 8
        return value

    def f4(self):
        value = struct.unpack_from(">f", self.data, self.pos)[0]
        self.pos += 4
        return value

    def f8(self):
        value = struct.unpack_from(">d", self.data, self.pos)[0]
        self.pos += 8
        return value

    def string(self):
        length = self.u2()
        value = self.data[self.pos:self.pos + length].decode("utf-8", "replace")
        self.pos += length
        return value


def read_payload(reader, tag):
    if tag == TAG_BYTE:
        return reader.i1()
    if tag == TAG_SHORT:
        return reader.u2()
    if tag == TAG_INT:
        return reader.i4()
    if tag == TAG_LONG:
        return reader.i8()
    if tag == TAG_FLOAT:
        return round(reader.f4(), 6)
    if tag == TAG_DOUBLE:
        return round(reader.f8(), 9)
    if tag == TAG_BYTE_ARRAY:
        return list(reader.data[reader.pos:reader.pos + reader.i4()])
    if tag == TAG_STRING:
        return reader.string()
    if tag == TAG_LIST:
        item = reader.u1()
        length = reader.i4()
        return [read_payload(reader, item) for _ in range(length)]
    if tag == TAG_COMPOUND:
        result = {}
        while True:
            child = reader.u1()
            if child == TAG_END:
                return result
            name = reader.string()
            result[name] = read_payload(reader, child)
    if tag == TAG_INT_ARRAY:
        return [reader.i4() for _ in range(reader.i4())]
    if tag == TAG_LONG_ARRAY:
        return [reader.i8() for _ in range(reader.i4())]
    raise ValueError("unknown NBT tag %d at %d" % (tag, reader.pos))


def read_nbt(data):
    reader = Reader(data)
    tag = reader.u1()
    reader.string()  # root name
    return read_payload(reader, tag)


def read_chunks(region_path):
    data = open(region_path, "rb").read()
    if len(data) < 8192:
        return
    for index in range(1024):
        offset = int.from_bytes(data[index * 4:index * 4 + 3], "big")
        count = data[index * 4 + 3]
        if offset == 0 or count == 0:
            continue
        start = offset * 4096
        length = struct.unpack_from(">I", data, start)[0]
        compression = data[start + 4]
        payload = data[start + 5:start + 4 + length]
        if compression == 1:
            import gzip
            raw = gzip.decompress(payload)
        elif compression == 2:
            raw = zlib.decompress(payload)
        else:
            raw = payload
        try:
            chunk = read_nbt(raw)
        except Exception:  # pragma: no cover - a corrupt chunk is worth skipping
            continue
        yield chunk


def find_block_entities(chunk):
    if isinstance(chunk.get("block_entities"), list):
        return chunk["block_entities"]
    level = chunk.get("Level")
    if isinstance(level, dict) and isinstance(level.get("block_entities"), list):
        return level["block_entities"]
    for value in chunk.values():
        if isinstance(value, dict) and isinstance(value.get("block_entities"), list):
            return value["block_entities"]
    return []


LINE_POSITIONS = {
    "feed_tank": (8, 201, -2),
    "feed_pump": (8, 201, -3),
    "heater": (9, 201, -3),
    "cstr": (9, 202, -3),
    "flash": (9, 202, -2),
    "recycle_pump": (8, 202, -2),
    "heat_exchanger": (9, 203, -2),
    "product_tank": (10, 203, -2),
}

MOLAR = {
    "ethanol": 46.07,
    "acetic_acid": 60.05,
    "sulfuric_acid": 98.08,
    "ethyl_acetate": 88.11,
    "water": 18.02,
}

# Charge written by scenario/datapack/data/p3_gui_test/functions/reset_line.mcfunction.
INITIAL_ETHANOL_MOL = 1563.313 / 46.07 + 44.093 / 46.07
INITIAL_ESTER_MOL = 1036.338 / 88.11


def container_state(raw):
    if not isinstance(raw, dict):
        return None
    contents = {}
    for entry in raw.get("contents", []):
        if isinstance(entry, dict):
            contents[entry.get("id", "?")] = round(float(entry.get("mass", 0.0)), 6)
    return {
        "capacity_ml": raw.get("capacity"),
        "temperature_c": raw.get("temperature"),
        "contents_g": contents,
        "total_mass_g": round(sum(contents.values()), 6),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--save", required=True, help="singleplayer save directory")
    parser.add_argument("--out", default="", help="JSON output path")
    args = parser.parse_args()

    region_dir = os.path.join(args.save, "region")
    if not os.path.isdir(region_dir):
        raise SystemExit("no region directory in " + args.save)

    found = {}
    for name in sorted(os.listdir(region_dir)):
        if not name.startswith("r.") or not name.endswith(".mca"):
            continue
        for chunk in read_chunks(os.path.join(region_dir, name)):
            for entry in find_block_entities(chunk):
                if not isinstance(entry, dict):
                    continue
                pos = (entry.get("x"), entry.get("y"), entry.get("z"))
                for device, coords in LINE_POSITIONS.items():
                    if pos == coords:
                        found[device] = entry

    containers = {}
    for device, entry in found.items():
        containers[device] = {
            "block_entity_id": entry.get("id"),
            "container": container_state(entry.get("container")),
            "settings": entry.get("settings"),
            "speed_rpm": entry.get("speed_rpm"),
            "tank": container_state(entry.get("tank")),
            "status": entry.get("status"),
        }

    def mass(device, species, path="container"):
        state = containers.get(device, {}).get(path)
        if not state:
            return 0.0
        return state["contents_g"].get(species, 0.0)

    ethanol_final = sum(mass(device, "ethanol") + mass(device, "ethanol", "tank")
                        for device in LINE_POSITIONS)
    ester_final = sum(mass(device, "ethyl_acetate") + mass(device, "ethyl_acetate", "tank")
                      for device in LINE_POSITIONS)
    ethanol_final_mol = ethanol_final / 46.07
    ester_final_mol = ester_final / 88.11
    ester_formed_mol = ester_final_mol - INITIAL_ESTER_MOL
    ethanol_consumed_mol = INITIAL_ETHANOL_MOL - ethanol_final_mol

    product = mass("product_tank", "ethyl_acetate")
    product_total = (containers.get("product_tank", {}).get("container") or {}).get("total_mass_g", 0.0)

    def mole_fraction_ethanol(device, path="container"):
        state = containers.get(device, {}).get(path)
        if not state:
            return 0.0
        total_mol = 0.0
        ethanol_mol = 0.0
        for species, grams in state["contents_g"].items():
            mol = grams / MOLAR.get(species, 1.0)
            total_mol += mol
            if species == "ethanol":
                ethanol_mol = mol
        return ethanol_mol / total_mol if total_mol > 0 else 0.0

    feed_x = mole_fraction_ethanol("feed_tank")
    cstr_x = mole_fraction_ethanol("cstr")
    result = {
        "save": os.path.abspath(args.save),
        "devices_found": sorted(found.keys()),
        "containers": containers,
        "derived": {
            "initial_ethanol_mol": round(INITIAL_ETHANOL_MOL, 5),
            "initial_ester_mol": round(INITIAL_ESTER_MOL, 5),
            "final_ethanol_mol": round(ethanol_final_mol, 5),
            "final_ester_mol": round(ester_final_mol, 5),
            "ester_formed_mol": round(ester_formed_mol, 5),
            "ester_formed_g": round(ester_formed_mol * 88.11, 3),
            "overall_conversion_xov": round(ester_formed_mol / INITIAL_ETHANOL_MOL, 5),
            "selectivity": round(ester_formed_mol / ethanol_consumed_mol, 5) if ethanol_consumed_mol > 0 else None,
            "feed_mole_fraction_ethanol": round(feed_x, 6),
            "cstr_mole_fraction_ethanol": round(cstr_x, 6),
            "single_pass_conversion_estimate": round(1.0 - cstr_x / feed_x, 5) if feed_x > 0 else None,
            "product_ester_g": round(product, 4),
            "product_total_g": round(product_total, 4),
            "product_purity_wt": round(product / product_total, 5) if product_total > 0 else None,
        },
        "notes": [
            "overall conversion = ester formed / initial ethanol charge (1:1 stoichiometry)",
            "single-pass estimate = 1 - x(ethanol) reactor holdup / x(ethanol) feed tank, "
            "the well-mixed CSTR outlet has the holdup composition (steady-state basis)",
        ],
    }
    text = json.dumps(result, indent=2, ensure_ascii=False)
    if args.out:
        open(args.out, "w", encoding="utf-8").write(text + "\n")
        print("wrote", args.out)
    else:
        print(text)


if __name__ == "__main__":
    main()
