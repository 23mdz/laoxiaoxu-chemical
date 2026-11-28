"""Stage 2: port types, seal/leak, port registry, scanner mating, panel/command diagnostics."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ------------------------------------------------- ApparatusType: port type
    p = SRC / "apparatus" / "ApparatusType.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        String prompt,
        double condensingEfficiency
)""", """        String prompt,
        double condensingEfficiency,
        PortType portType
)""")
    p.write_text(t, encoding="utf-8")
    print("ApparatusType.portType added")

    p = SRC / "apparatus" / "ApparatusRegistry.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        double condensingEfficiency = o.has("condensing_efficiency") ? o.get("condensing_efficiency").getAsDouble() : 1.0;
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt, condensingEfficiency);""",
                 """        double condensingEfficiency = o.has("condensing_efficiency") ? o.get("condensing_efficiency").getAsDouble() : 1.0;
        PortType portType = o.has("port_type") ? PortType.parse(o.get("port_type").getAsString())
                : PortType.defaultFor(shape);
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt,
                condensingEfficiency, portType);""")
    p.write_text(t, encoding="utf-8")
    print("ApparatusRegistry parses port_type")

    # ------------------------------------------------- container: leaking seal
    p = SRC / "container" / "IChemicalContainer.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    default void setPressureBoostKpa(double boostKpa)
    {
    }
}""", """    default void setPressureBoostKpa(double boostKpa)
    {
    }

    /** True when a mismatched joint makes the vessel leak (seal overridden). */
    default boolean isSealLeaking()
    {
        return false;
    }

    default void setSealLeaking(boolean leaking)
    {
    }
}""")
    p.write_text(t, encoding="utf-8")
    print("IChemicalContainer seal-leak defaults added")

    p = SRC / "container" / "SimpleChemicalContainer.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("    private boolean sealed;", "    private boolean sealed;\n    /** Transient: set when a mounted piece does not match the neck port. */\n    private boolean sealLeaking;")
    t = t.replace("""    public boolean isSealed()
    {
        return sealed;
    }""", """    public boolean isSealed()
    {
        return sealed && !sealLeaking;
    }""")
    t = t.replace("""    public void setSealed(boolean sealed)
    {""", """    @Override
    public boolean isSealLeaking()
    {
        return sealLeaking;
    }

    @Override
    public void setSealLeaking(boolean leaking)
    {
        this.sealLeaking = leaking;
    }

    public void setSealed(boolean sealed)
    {""")
    p.write_text(t, encoding="utf-8")
    print("SimpleChemicalContainer leaks when a joint is mismatched")

    # ------------------------------------------------- vessel: seal computation
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("import com.chemical.apparatus.network.ApparatusNetwork;",
                  "import com.chemical.apparatus.PortRegistry;\nimport com.chemical.apparatus.SealState;\nimport com.chemical.apparatus.network.ApparatusNetwork;")
    t = t.replace("        be.updatePressureBoost();", "        be.updatePressureBoost();\n        be.updatePortSeal();")
    t = t.replace("""    /** Applies the compressor below as a pressure boost (sealed vessels only). */""",
                  """    /** Recomputes whether the neck assembly leaks and mirrors it into the container. */
    public void updatePortSeal()
    {
        container.setSealLeaking(getPortSeal() == SealState.LEAK);
    }

    /** Current seal state of the mounted pieces against this vessel's neck. */
    public SealState getPortSeal()
    {
        return PortRegistry.sealOf(apparatusId, attachments);
    }

    /** Applies the compressor below as a pressure boost (sealed vessels only). */""")
    t = t.replace("""        attachments.add(attachmentId);
        if (com.chemical.apparatus.ApparatusRegistry.get(attachmentId)""",
                  """        attachments.add(attachmentId);
        updatePortSeal();
        if (com.chemical.apparatus.ApparatusRegistry.get(attachmentId)""")
    t = t.replace("""        String id = attachments.remove(attachments.size() - 1);""",
                  """        String id = attachments.remove(attachments.size() - 1);
        updatePortSeal();""")
    t = t.replace("""        state.put("attachments", Integer.toString(attachments.size()));""",
                  """        state.put("attachments", Integer.toString(attachments.size()));
        state.put("seal", getPortSeal().name());""")
    t = t.replace("""        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }""", """        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
        updatePortSeal();
    }""")
    p.write_text(t, encoding="utf-8")
    print("VesselBlockEntity computes port seal")

    # ------------------------------------------------- pump + vessel face ports
    p = SRC / "blockentity" / "PumpBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("import com.chemical.apparatus.network.NetworkPort;",
                  "import com.chemical.apparatus.PortType;\nimport com.chemical.apparatus.SealState;\nimport com.chemical.apparatus.network.NetworkPort;")
    t = t.replace("            ports.add(NetworkPort.face(dir, false, connects));",
                  "            ports.add(NetworkPort.of(dir, PortType.TUBE, SealState.OPEN, connects));")
    p.write_text(t, encoding="utf-8")
    print("Pump face ports typed TUBE")

    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("import com.chemical.apparatus.PortRegistry;",
                  "import com.chemical.apparatus.PortRegistry;\nimport com.chemical.apparatus.PortType;")
    t = t.replace("            ports.add(NetworkPort.face(dir, sealed, connects));",
                  "            ports.add(NetworkPort.of(dir, PortType.TUBE,\n"
                  "                    sealed ? SealState.SEALED : SealState.OPEN, connects));")
    p.write_text(t, encoding="utf-8")
    print("Vessel face ports typed TUBE")

    # ------------------------------------------------- scanner: mate rule
    p = SRC / "apparatus" / "network" / "TopologyScanner.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    private static boolean portConnects(NetworkNode node, Direction face)
    {
        for (NetworkPort port : node.getPorts())
            if (port.face() == face && port.connects()) return true;
        return false;
    }""", """    private static boolean portConnects(NetworkNode node, Direction face)
    {
        for (NetworkPort port : node.getPorts())
            if (port.face() == face && port.connects() && port.seal() != PortType.NONE
                    && com.chemical.apparatus.PortType.canMate(port.type(), com.chemical.apparatus.PortType.TUBE))
                return true;
        return false;
    }""")
    p.write_text(t, encoding="utf-8")
    print("Scanner mates port standards")

    # ------------------------------------------------- panel leak warning
    p = SRC / "client" / "ReactorScreen.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        if (Safety.isBumping(container, vessel.isStirredByMachine()))
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_bumping"));""",
                 """        if (Safety.isBumping(container, vessel.isStirredByMachine()))
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_bumping"));
        if (vessel.getPortSeal() == com.chemical.apparatus.SealState.LEAK)
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_leak"));""")
    p.write_text(t, encoding="utf-8")
    print("Reactor panel shows joint leak")

    # ------------------------------------------------- startup: build port table
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("        ApparatusRegistry.loadBuiltin();",
                  "        ApparatusRegistry.loadBuiltin();\n        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();")
    p.write_text(t, encoding="utf-8")
    print("PortRegistry built from apparatus")

    # ------------------------------------------------- lang
    p = ROOT / "art" / "data_gen.py"
    t = p.read_text(encoding="utf-8")
    t = t.replace('"chemical.reactor.warn_bumping": "WARNING: bumping (superheated)",',
                  '"chemical.reactor.warn_bumping": "WARNING: bumping (superheated)",\n'
                  '           "chemical.reactor.warn_leak": "WARNING: joint leak (port mismatch)",')
    t = t.replace('"chemical.reactor.warn_bumping": "警告：暴沸（过热）",',
                  '"chemical.reactor.warn_bumping": "警告：暴沸（过热）",\n'
                  '           "chemical.reactor.warn_leak": "警告：接口漏气（口径不匹配）",')
    p.write_text(t, encoding="utf-8")
    print("lang leak warning added")


if __name__ == "__main__":
    main()
