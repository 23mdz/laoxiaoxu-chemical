#!/usr/bin/env python3
"""Write a Minecraft ``servers.dat`` (gzip-compressed NBT) with one server.

The client GUI test must join a server without typing the address (the game
window may run a zh-CN keyboard layout where synthetic text is swallowed), so
the server is pre-registered in the multiplayer list instead.

Usage:
    python tools/gui_test/make-servers-dat.py ^
        --instance D:\\hmcl\\.minecraft\\versions\\ch-test ^
        --name "P3 GUI Server" --address 127.0.0.1:25565
"""

import argparse
import gzip
import os
import struct

TAG_END = 0
TAG_BYTE = 1
TAG_INT = 3
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10


def _name(value: str) -> bytes:
    encoded = value.encode("utf-8")
    return struct.pack(">H", len(encoded)) + encoded


def tag_string(name: str, value: str) -> bytes:
    encoded = value.encode("utf-8")
    return bytes([TAG_STRING]) + _name(name) + struct.pack(">H", len(encoded)) + encoded


def tag_byte(name: str, value: int) -> bytes:
    return bytes([TAG_BYTE]) + _name(name) + struct.pack(">b", value)


def tag_int(name: str, value: int) -> bytes:
    return bytes([TAG_INT]) + _name(name) + struct.pack(">i", value)


def compound(name: str, *payload: bytes) -> bytes:
    return bytes([TAG_COMPOUND]) + _name(name) + b"".join(payload) + bytes([TAG_END])


def list_of_compounds(name: str, items) -> bytes:
    body = b"".join(compound("", *item) for item in items)
    header = bytes([TAG_LIST]) + _name(name) + bytes([TAG_COMPOUND]) + struct.pack(">i", len(items))
    return header + body


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--instance", required=True)
    parser.add_argument("--name", default="P3 GUI Server")
    parser.add_argument("--address", default="127.0.0.1:25565")
    args = parser.parse_args()

    entry = (
        tag_string("name", args.name),
        tag_string("ip", args.address),
        tag_byte("acceptTextures", 1),
    )
    root = compound("", list_of_compounds("servers", [entry]))

    path = os.path.join(args.instance, "servers.dat")
    with gzip.open(path, "wb") as handle:
        handle.write(root)
    print("wrote", path, "->", args.address, "as", repr(args.name))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
