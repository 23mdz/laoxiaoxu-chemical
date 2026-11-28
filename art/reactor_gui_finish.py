"""Finish reactor GUI wiring: call site + world test."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    p = SRC / "interaction" / "VesselInteractions.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        result = measure(level, player, vessel, held);''',
                  '''        result = openStatus(level, pos, player, vessel, held);''')
    p.write_text(t, encoding="utf-8")
    print("interaction call site switched to openStatus")

    p = SRC / "debug" / "WorldIntegrationSelfTest.java"
    t = p.read_text(encoding="utf-8")
    if "reactionProgress" not in t:
        t = t.replace('''    /** A sealed vessel that gets too hot vents its gas through the safety step. */''',
                      '''    /** The block update tag carries the reaction progress for the GUI. */
    private static void reactorSyncTag()
    {
        BlockPos pos = area(2);
        Block vessel = blockOf("beaker");
        level.setBlock(pos, vessel.defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
        {
            check("reactor sync vessel placed", false);
            return;
        }
        var tag = be.getUpdateTag();
        check("update tag carries reaction progress", tag.contains("reactionProgress"));
        check("update tag carries active reaction", tag.contains("activeReaction"));
    }

    /** A sealed vessel that gets too hot vents its gas through the safety step. */''')
        t = t.replace("            pressureVenting();", "            pressureVenting();\n            reactorSyncTag();")
        p.write_text(t, encoding="utf-8")
        print("world reactor sync test added")


if __name__ == "__main__":
    main()
