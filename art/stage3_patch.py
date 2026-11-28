"""Stage 3 wiring: physical distillation/filter/separation through the network."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ------------------------------------------- host: network capability flags
    p = SRC / "reaction" / "VesselReactionHost.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        Level level = getLevel();
        if (level == null) return false;
        BlockState below = level.getBlockState(getBlockPos().below());""",
                  """        Level level = getLevel();
        if (level == null) return false;

        // stage 3: a vessel with a condenser/column + adjacent receiver uses the
        // continuous network path instead of the one-shot unit-operation reaction
        if (flag.equals("NETWORK_DISTILL"))
            return com.chemical.apparatus.network.nodes.DistillationNode.isNetworkDistilling(vessel);
        if (flag.equals("NETWORK_FILTER"))
            return com.chemical.apparatus.network.nodes.FilterNode.isNetworkFiltering(vessel);
        if (flag.equals("NETWORK_SEPARATE"))
            return com.chemical.apparatus.network.nodes.SeparatorNode.isNetworkSeparating(vessel);

        BlockState below = level.getBlockState(getBlockPos().below());""")
    p.write_text(t, encoding="utf-8")
    print("VesselReactionHost exposes network flags")

    # ------------------------------------------- engine: skip one-shot ops
    p = SRC / "reaction" / "ReactionEngine.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""            if ("filter".equals(r.op()))
            {""", """            if ("filter".equals(r.op()))
            {
                if (host.supports("NETWORK_FILTER")) continue;""")
    t = t.replace("""            if ("extract".equals(r.op()))
            {""", """            if ("extract".equals(r.op()))
            {
                if (host.supports("NETWORK_SEPARATE")) continue;""")
    t = t.replace("""            if ("distill".equals(r.op()))
            {
                // a reflux condenser returns the condensate: nothing is collected
                if (host.supports("REFLUX")) continue;""",
                  """            if ("distill".equals(r.op()))
            {
                // stage 3: the network node path handles distillation continuously
                if (host.supports("NETWORK_DISTILL")) continue;
                // a reflux condenser returns the condensate: nothing is collected
                if (host.supports("REFLUX")) continue;""")
    p.write_text(t, encoding="utf-8")
    print("ReactionEngine defers to the network path")

    # ------------------------------------------- vessel: network node tick
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    public void onNetworkTick(ApparatusNetwork network)
    {
        // stage 1 keeps the existing ReactionEngine tick untouched
    }""", """    public void onNetworkTick(ApparatusNetwork network)
    {
        com.chemical.apparatus.network.nodes.DistillationNode.tick(level, this);
        com.chemical.apparatus.network.nodes.FilterNode.tick(level, this);
        com.chemical.apparatus.network.nodes.SeparatorNode.tick(level, this);
    }""")
    p.write_text(t, encoding="utf-8")
    print("VesselBlockEntity runs network nodes")

    # ------------------------------------------- command: visual description
    p = SRC / "command" / "ChemicalCommands.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        source.sendSuccess(() -> Component.literal(String.format(
                "network @%s: %d nodes, %d edges, %s, tick %d us, %d ticks",
                network.seed().toShortString(), network.nodeCount(), network.edgeCount(),
                network.active() ? "ACTIVE" : "idle", network.lastTickCostNs() / 1000,
                network.tickCount())), false);
        for (var node : network.nodes())
            source.sendSuccess(() -> Component.literal("  " + node.getNodeKind() + " "
                    + node.getNodePos().toShortString() + " " + node.getNodeState()), false);""",
                  """        source.sendSuccess(() -> Component.literal(String.format(
                "network @%s: %d nodes, %d edges, %s, tick %d us, %d ticks",
                network.seed().toShortString(), network.nodeCount(), network.edgeCount(),
                network.active() ? "ACTIVE" : "idle", network.lastTickCostNs() / 1000,
                network.tickCount())), false);
        for (String line : com.chemical.apparatus.network.NetworkVisualState.describe(network, player.level()))
            source.sendSuccess(() -> Component.literal("  " + line), false);""")
    p.write_text(t, encoding="utf-8")
    print("debug network prints visual state")

    # ------------------------------------------- self-test: physical distillation
    p = SRC / "debug" / "NetworkSelfTest.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("            chainAndSplit();", "            chainAndSplit();\n            networkDistillation();")
    t = t.replace("    private static void chainAndSplit()", """    private static void networkDistillation()
    {
        com.chemical.apparatus.network.nodes.DistillationNode.resetForTests();
        BlockPos base = clearArea(8);
        level.setBlock(base, blockOf("round_flask").defaultBlockState(), 3);
        level.setBlock(base.east(), blockOf("beaker").defaultBlockState(), 3);
        if (!(level.getBlockEntity(base) instanceof VesselBlockEntity flask)
                || !(level.getBlockEntity(base.east()) instanceof VesselBlockEntity receiver))
        {
            check("distillation setup placed", false);
            return;
        }
        flask.addAttachment("distilling_head");
        flask.addAttachment("liebig_condenser");
        flask.getContainer().insert("ethanol", 100.0);
        flask.getContainer().insert("water", 50.0);
        flask.getContainer().setTemperature(90.0);

        check("network distillation path is detected",
                com.chemical.apparatus.network.nodes.DistillationNode.isNetworkDistilling(flask));
        for (int i = 0; i < 10; i++) com.chemical.apparatus.network.nodes.DistillationNode.step(level, flask);
        check("receiver collects the light fraction ("
                        + String.format("%.1f", receiver.getContainer().getMass("ethanol")) + " g)",
                receiver.getContainer().getMass("ethanol") > 1.0);

        receiver.getContainer().insert("water", receiver.getContainer().getFreeVolume() - 0.5);
        int before = com.chemical.apparatus.network.nodes.DistillationNode.overflowEvents();
        com.chemical.apparatus.network.nodes.DistillationNode.step(level, flask);
        check("receiver overflow is diagnosed",
                com.chemical.apparatus.network.nodes.DistillationNode.overflowEvents() > before);

        var standalone = new StubHost(new com.chemical.container.SimpleChemicalContainer(1000),
                java.util.Set.of("DISTILLS", "CONDENSES"));
        check("standalone op:distill stays available", !standalone.supports("NETWORK_DISTILL"));
    }

    private static void chainAndSplit()""")
    p.write_text(t, encoding="utf-8")
    print("network distillation self-test added")


if __name__ == "__main__":
    main()
