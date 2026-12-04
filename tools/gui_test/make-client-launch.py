#!/usr/bin/env python3
"""Generate a Windows launch script for an HMCL-managed Minecraft instance.

The P3 GUI acceptance test drives the real client that is installed in
``D:\\hmcl\\.minecraft\\versions\\ch-test``. HMCL writes a fully resolved
``<version>.json`` next to the instance; this tool expands its placeholders
into the java command line the same way HMCL does, so the test does not depend
on a previously generated (and otherwise untracked) launcher script.

Usage:
    python tools/gui_test/make-client-launch.py ^
        --instance D:\\hmcl\\.minecraft\\versions\\ch-test ^
        --player laoxiaoxu --width 1280 --height 720 ^
        --out tools/gui_test/evidence/client/client-launch.generated.bat

The generated script is written for a cmd.exe window; run it with
``Start-Process cmd -ArgumentList '/c', '<bat>'``.
"""

import argparse
import glob
import json
import os
import struct
import uuid


def offline_uuid(player: str) -> str:
    """Same UUID the vanilla server derives for an offline-mode player."""
    return str(uuid.UUID(bytes=__import__("hashlib").md5(
        ("OfflinePlayer:" + player).encode("utf-8")).digest(), version=3))


def rule_applies(rule, values):
    """True when a mojang argument/library rule matches this environment."""
    target = rule.get("os", {})
    if target.get("name") and target["name"] != "windows":
        return False
    if target.get("arch") and target["arch"] != "x86_64":
        return False
    for name, expected in rule.get("features", {}).items():
        if values.get("feature_" + name, False) != expected:
            return False
    return True


def expand(argument, values):
    if isinstance(argument, dict):
        rules = argument.get("rules")
        if rules is None:
            allowed = True
        else:
            allowed = False
            for rule in rules:
                if rule_applies(rule, values):
                    allowed = rule.get("action") == "allow"
        if not allowed:
            return []
        argument = argument.get("value", [])
    if isinstance(argument, list):
        result = []
        for item in argument:
            result.extend(expand(item, values))
        return result
    return [argument]


def substitute(text, values):
    for key, value in values.items():
        text = text.replace("${" + key + "}", str(value))
    return text


def library_applies(library):
    """Honour the mojang library rules for this platform (Windows x86_64)."""
    rules = library.get("rules")
    if not rules:
        return True
    current = {"os": "windows", "arch": "x86_64"}
    allowed = False
    for rule in rules:
        target = rule.get("os", {})
        if target.get("name") and target["name"] != current["os"]:
            continue  # rule does not apply to this platform
        if target.get("arch") and target["arch"] != current["arch"]:
            continue
        if rule.get("action") == "allow":
            allowed = True
        elif rule.get("action") == "disallow":
            allowed = False
    return allowed


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--instance", required=True)
    parser.add_argument("--player", default="laoxiaoxu")
    parser.add_argument("--width", type=int, default=1280)
    parser.add_argument("--height", type=int, default=720)
    parser.add_argument("--mem", default="4G")
    parser.add_argument("--java", default="")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    instance = os.path.abspath(args.instance)
    mc_root = os.path.dirname(os.path.dirname(instance))
    libraries = os.path.join(mc_root, "libraries")
    assets = os.path.join(mc_root, "assets", "indexes")

    preferred = os.path.join(instance, os.path.basename(os.path.normpath(instance)) + ".json")
    candidates = [preferred] if os.path.exists(preferred) else []
    candidates += [p for p in glob.glob(os.path.join(instance, "*.json"))
                   if os.path.basename(p) not in ("usercache.json", "usernamecache.json")
                   and p not in candidates]
    profile = None
    profile_path = None
    for candidate in candidates:
        try:
            with open(candidate, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except (ValueError, OSError):
            continue
        if isinstance(data, dict) and "mainClass" in data:
            profile = data
            profile_path = candidate
            break
    if profile is None:
        raise SystemExit("no usable launch json in " + instance)

    version_name = profile.get("id", "ch-test")
    jar_name = profile.get("jar", version_name) + ".jar"

    # ---- classpath: primary jar + every declared library ------------------
    classpath = [os.path.join(instance, jar_name)]
    for library in profile.get("libraries", []):
        if not library_applies(library):
            continue
        artifact = library.get("downloads", {}).get("artifact")
        if not artifact:
            continue
        path = os.path.join(libraries, artifact["path"].replace("/", os.sep))
        if not os.path.exists(path):
            raise SystemExit("missing library: " + path)
        classpath.append(path)

    # ---- java runtime: prefer the HMCL runtime bundled with this profile ---
    java = args.java
    if not java:
        candidates = []
        hmcl_root = os.path.join(os.environ.get("APPDATA", ""), ".hmcl", "java")
        candidates.extend(glob.glob(os.path.join(hmcl_root, "**", "bin", "java.exe"), recursive=True))
        candidates.extend(glob.glob(r"C:\Program Files\*.jdk*\bin\java.exe"))
        candidates.extend(glob.glob(r"C:\Program Files\Java\*\bin\java.exe"))
        candidates.append(os.path.join("F:" + os.sep, "mod", "tools", "jdk17", "bin", "java.exe"))
        for candidate in candidates:
            if os.path.exists(candidate):
                java = candidate
                break
    if not java or not os.path.exists(java):
        raise SystemExit("no java.exe found; pass --java")

    natives = os.path.join(instance, "natives-windows-x86_64")
    if not os.path.isdir(natives):
        natives = os.path.join(instance, "natives-windows")

    values = {
        # launcher placeholders
        "auth_player_name": args.player,
        "version_name": version_name,
        "game_directory": instance,
        "assets_root": os.path.join(mc_root, "assets"),
        "assets_index_name": profile.get("assets", "5"),
        "auth_uuid": offline_uuid(args.player),
        "auth_access_token": "0",
        "clientid": "",
        "auth_xuid": "",
        "user_type": "legacy",
        "version_type": "HMCL 3.17.3",
        "resolution_width": args.width,
        "resolution_height": args.height,
        "launcher_name": "HMCL",
        "launcher_version": "3.17.3",
        "natives_directory": natives,
        "library_directory": libraries,
        "classpath": os.pathsep.join(classpath),
        "primary_jar_name": jar_name,
        "classpath_separator": os.pathsep,
        # feature flags: a normal windowed launch with a custom resolution
        "feature_is_demo_user": False,
        "feature_has_custom_resolution": True,
        "feature_has_quick_plays_support": False,
        "feature_is_quick_play_singleplayer": False,
        "feature_is_quick_play_multiplayer": False,
        "feature_is_quick_play_realms": False,
    }

    jvm_arguments = [substitute(a, values) for a in expand(profile.get("arguments", {}).get("jvm", []), values)]
    game_arguments = [substitute(a, values) for a in expand(profile.get("arguments", {}).get("game", []), values)]
    main_class = profile.get("mainClass", "net.minecraft.client.main.Main")

    extra_jvm = [
        "-Xmx" + args.mem,
        "-Dfile.encoding=UTF-8",
        # Forge 1.20.1 securejarhandler needs these module openings; HMCL adds
        # them around the version json, so a plain expansion of the json lacks
        # them and BootstrapLauncher dies with InaccessibleObjectException.
        "--add-opens", "java.base/java.util.jar=cpw.mods.securejarhandler",
        "--add-opens", "java.base/java.lang.invoke=cpw.mods.securejarhandler",
        "--add-exports", "java.base/sun.security.util=cpw.mods.securejarhandler",
        "--add-exports", "jdk.naming.dns/com.sun.jndi.dns=java.naming",
        "--add-modules", "ALL-MODULE-PATH",
    ]
    if os.path.exists(os.path.join(instance, "log4j2.xml")):
        extra_jvm.append("-Dlog4j.configurationFile=" + os.path.join(instance, "log4j2.xml"))
    extra_jvm.append("-Dminecraft.client.jar=" + os.path.join(instance, jar_name))

    def quote(part):
        part = str(part)
        if any(ch in part for ch in ' \t"') and not part.startswith('"'):
            return '"' + part + '"'
        return part

    command = [quote(java)] + [quote(a) for a in extra_jvm] + [quote(a) for a in jvm_arguments]
    if "-cp" not in jvm_arguments:
        command += ["-cp", quote(values["classpath"])]
    command += [main_class] + [quote(a) for a in game_arguments]

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8", newline="\r\n") as handle:
        handle.write("@echo off\n")
        handle.write("rem generated by tools/gui_test/make-client-launch.py\n")
        handle.write('cd /d "' + instance + '"\n')
        handle.write(" ".join(command) + "\n")

    print("profile  :", profile_path)
    print("java     :", java)
    print("classpath:", len(classpath), "entries")
    print("script   :", os.path.abspath(args.out))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
