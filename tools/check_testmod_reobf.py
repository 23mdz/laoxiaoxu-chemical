#!/usr/bin/env python3
"""V21.1: static mapping check for the chemical_test_industry addon jars.

The root JUnit tests consume the named-mapping addon jar
(build/libs/chemical_test_industry-0.1.0.jar). Production 1.20.1 needs the
reobfuscated jar (build/libs/chemical_test_industry-0.1.0-reobf.jar) whose
Minecraft/Forge references use SRG names (m_*/f_*), otherwise Forge fails with
NoSuchMethodError like BlockBehaviour$Properties.of().

This checker requires a JDK (javap). Usage:
    python tools/check_testmod_reobf.py \
        --javap F:/mod/tools/jdk17/bin/javap.exe \
        --named build/libs/chemical_test_industry-0.1.0.jar \
        --reobf build/libs/chemical_test_industry-0.1.0-reobf.jar

Exit code 0 only when every check passes.
"""
import argparse
import subprocess
import sys
import zipfile

# Class/method references that crashed the V21 production client (named jar).
NAMED_REFERENCES = [
    "BlockBehaviour$Properties.of:",
    "BlockBehaviour$Properties.strength:",
    "BlockBehaviour$Properties.sound:",
    "BlockBehaviour$Properties.noOcclusion:",
    "SoundType.METAL:",
]
# The same references after ForgeGradle reobf (MCP/official -> SRG).
SRG_REFERENCES = [
    "BlockBehaviour$Properties.m_284310_:",   # of()
    "BlockBehaviour$Properties.m_60978_:",    # strength(float)
    "BlockBehaviour$Properties.m_60918_:",    # sound(SoundType)
    "BlockBehaviour$Properties.m_60955_:",    # noOcclusion()
    "SoundType.f_56743_:",                    # METAL
]
CLASSES = [
    "com.chemical.testindustry.TestIndustryRegistries",
    "com.chemical.testindustry.block.RetortBlock",
    "com.chemical.testindustry.block.RetortBlockEntity",
    "com.chemical.testindustry.menu.RetortMenu",
]
REQUIRED_ENTRIES = [
    "META-INF/mods.toml",
    "META-INF/MANIFEST.MF",
    "pack.mcmeta",
    "data/chemical/content_pack.json",
    "data/chemical/substances.json",
    "assets/chemical_test_industry/blockstates/retort.json",
    "assets/chemical_test_industry/lang/en_us.json",
    "assets/chemical_test_industry/lang/zh_cn.json",
    "com/chemical/testindustry/TestIndustryMod.class",
]


def javap_class(javap, jar, cls):
    proc = subprocess.run(
        [javap, "-p", "-c", "-classpath", jar, cls],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if proc.returncode != 0:
        raise RuntimeError("javap failed for %s in %s: %s" % (cls, jar, proc.stderr.strip()))
    return proc.stdout


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--javap", default="javap", help="path to a JDK 17 javap executable")
    ap.add_argument("--named", required=True, help="named-mapping addon jar (dev/JUnit artifact)")
    ap.add_argument("--reobf", required=True, help="reobfuscated addon jar (production artifact)")
    args = ap.parse_args()

    results = []

    def check(name, ok, detail=""):
        results.append((name, ok, detail))
        print("[%s] %s%s" % ("PASS" if ok else "FAIL", name, (" :: " + detail) if detail else ""))

    def entries(path):
        with zipfile.ZipFile(path) as zf:
            return set(zf.namelist())

    named_entries = entries(args.named)
    reobf_entries = entries(args.reobf)
    check("named and reobf jars contain the same entries", named_entries == reobf_entries,
          "named=%d reobf=%d missing=%s extra=%s" % (
              len(named_entries), len(reobf_entries),
              sorted(named_entries - reobf_entries)[:5], sorted(reobf_entries - named_entries)[:5]))
    for entry in REQUIRED_ENTRIES:
        check("reobf jar contains %s" % entry, entry in reobf_entries)

    named_text = "\n".join(javap_class(args.javap, args.named, cls) for cls in CLASSES)
    reobf_text = "\n".join(javap_class(args.javap, args.reobf, cls) for cls in CLASSES)

    for marker in NAMED_REFERENCES:
        check("named jar still has named reference %s" % marker, marker in named_text,
              "JUnit/dev classpath stays on named mappings")
    for marker in NAMED_REFERENCES:
        check("reobf jar no longer has named reference %s" % marker, marker not in reobf_text)
    for marker in SRG_REFERENCES:
        check("reobf jar has SRG reference %s" % marker, marker in reobf_text)

    failed = sum(1 for _, ok, _ in results if not ok)
    print("RESULT: pass=%d fail=%d" % (len(results) - failed, failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
