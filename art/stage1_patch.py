"""Stage 1: apparatus network skeleton - BE nodes, pipe invalidation, scheduler tick, debug command, self-test."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def patch(path: Path, pairs) -> None:
    t = path.read_text(encoding="utf-8")
    for old, new in pairs:
        if old not in t:
            raise SystemExit(f"anchor not found in {path.name}: {old[:80]}")
        t = t.replace(old, new, 1)
    path.write_text(t, encoding="utf-8")


def main() -> None:
    # ---------------------------------------------------------------- Vessel BE
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("import com.chemical.reaction.VesselReactionHost;",
                  """import com.chemical.reaction.VesselReactionHost;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkScheduler;
import net.minecraft.core.Direction;
import java.util.LinkedHashMap;
import java.util.Map;""")
    t = t.replace("public class VesselBlockEntity extends BlockEntity",
                  "public class VesselBlockEntity extends BlockEntity implements NetworkNode")
    anchor = """    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()"""
    methods = """    // ------------------------------------------------------- network node ----

    @Override
    public BlockPos getNodePos()
    {
        return worldPosition;
    }

    @Override
    public Level getNodeLevel()
    {
        return level;
    }

    @Override
    public String getNodeKind()
    {
        return "vessel";
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        boolean sealed = container.isSealed();
        for (Direction dir : Direction.values())
        {
            var next = level.getBlockState(worldPosition.relative(dir));
            boolean connects = next.getBlock() instanceof com.chemical.block.PipeBlock
                    || next.getBlock() instanceof com.chemical.block.PumpBlock
                    || next.getBlock() instanceof com.chemical.block.VesselBlock;
            ports.add(NetworkPort.face(dir, sealed, connects));
        }
        return ports;
    }

    @Override
    public void onNetworkTick(ApparatusNetwork network)
    {
        // stage 1 keeps the existing ReactionEngine tick untouched
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("apparatus", apparatusId);
        state.put("temp", String.format("%.1f", container.getTemperature()));
        state.put("sealed", Boolean.toString(container.isSealed()));
        state.put("contents", Integer.toString(container.getContents().size()));
        state.put("attachments", Integer.toString(attachments.size()));
        return state;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !container.isEmpty() || isHeatedByMachine() || hasHeatSource()
                || container.getTemperature() > ROOM_TEMPERATURE + 0.5;
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()"""
    if anchor not in t:
        raise SystemExit("vessel getUpdatePacket anchor missing")
    t = t.replace(anchor, methods, 1)
    p.write_text(t, encoding="utf-8")
    print("VesselBlockEntity implements NetworkNode")

    # ---------------------------------------------------------------- Pump BE
    p = SRC / "blockentity" / "PumpBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("import com.chemical.container.SimpleChemicalContainer;",
                  """import com.chemical.container.SimpleChemicalContainer;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkScheduler;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;""")
    t = t.replace("public class PumpBlockEntity extends BlockEntity",
                  "public class PumpBlockEntity extends BlockEntity implements NetworkNode")
    anchor = """    @Override
    public void load(CompoundTag tag)"""
    methods = """    // ------------------------------------------------------- network node ----

    @Override
    public BlockPos getNodePos()
    {
        return worldPosition;
    }

    @Override
    public Level getNodeLevel()
    {
        return level;
    }

    @Override
    public String getNodeKind()
    {
        return "pump";
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        for (Direction dir : Direction.values())
        {
            var next = level.getBlockState(worldPosition.relative(dir));
            boolean connects = next.getBlock() instanceof com.chemical.block.PipeBlock
                    || next.getBlock() instanceof com.chemical.block.PumpBlock
                    || next.getBlock() instanceof VesselBlockEntity
                    || next.getBlock() instanceof com.chemical.block.VesselBlock;
            ports.add(NetworkPort.face(dir, false, connects));
        }
        return ports;
    }

    @Override
    public void onNetworkTick(ApparatusNetwork network)
    {
        // stage 1 keeps the existing pump tick untouched
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("tank", tank.getContents().isEmpty() ? "empty" : tank.getContents().toString());
        state.put("extract", Boolean.toString(level != null && level.getBlockState(worldPosition)
                .getValue(PumpBlock.EXTRACT)));
        return state;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !tank.isEmpty()
                || (level != null && level.getBlockState(worldPosition).getValue(PumpBlock.EXTRACT));
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }

    @Override
    public void load(CompoundTag tag)"""
    if anchor not in t:
        raise SystemExit("pump load anchor missing")
    t = t.replace(anchor, methods, 1)
    p.write_text(t, encoding="utf-8")
    print("PumpBlockEntity implements NetworkNode")

    # ---------------------------------------------------------------- PipeBlock
    p = SRC / "block" / "PipeBlock.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean moving)
    {
        if (level.isClientSide) return;
        refreshConnections(level, pos);
    }""","""    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean moving)
    {
        if (level.isClientSide) return;
        refreshConnections(level, pos);
        com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moving)
    {
        super.onPlace(state, level, pos, oldState, moving);
        if (!level.isClientSide)
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving)
    {
        if (!level.isClientSide && !state.is(newState.getBlock()))
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        super.onRemove(state, level, pos, newState, moving);
    }""")
    p.write_text(t, encoding="utf-8")
    print("PipeBlock invalidates topology")

    # ---------------------------------------------------------------- VesselBlock
    p = SRC / "block" / "VesselBlock.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("            vessel.getAttachments().clear();",
                  """            vessel.getAttachments().clear();
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);""")
    p.write_text(t, encoding="utf-8")
    print("VesselBlock invalidates topology on removal")

    # ---------------------------------------------------------------- ChemicalMod
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::registerCommands);",
                  """        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::registerCommands);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onLevelTick);""")
    t = t.replace("    private void registerCommands(net.minecraftforge.event.RegisterCommandsEvent event)",
                  """    /** Drives the apparatus-network scheduler once per server level tick. */
    private void onLevelTick(net.minecraftforge.event.TickEvent.LevelTickEvent event)
    {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        if (event.level.isClientSide) return;
        com.chemical.apparatus.network.NetworkScheduler.tick(event.level);
    }

    private void registerCommands(net.minecraftforge.event.RegisterCommandsEvent event)""")
    p.write_text(t, encoding="utf-8")
    print("ChemicalMod ticks NetworkScheduler")

    # ---------------------------------------------------------------- commands
    p = SRC / "command" / "ChemicalCommands.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource()))))""",
                  """                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))
                        .then(Commands.literal("network").executes(ctx -> debugNetwork(ctx.getSource()))))""")
    t = t.replace("    private static int debugReactor(CommandSourceStack source)",
                  """    private static int debugNetwork(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr))
        {
            source.sendFailure(Component.literal("look at a pipe / vessel / pump"));
            return 0;
        }
        var network = com.chemical.apparatus.network.NetworkScheduler.networkAt(player.level(), bhr.getBlockPos());
        if (network == null)
        {
            source.sendSuccess(() -> Component.literal(
                    "no apparatus network at " + bhr.getBlockPos().toShortString()), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(String.format(
                "network @%s: %d nodes, %d edges, %s, tick %d us, %d ticks",
                network.seed().toShortString(), network.nodeCount(), network.edgeCount(),
                network.active() ? "ACTIVE" : "idle", network.lastTickCostNs() / 1000,
                network.tickCount())), false);
        for (var node : network.nodes())
            source.sendSuccess(() -> Component.literal("  " + node.getNodeKind() + " "
                    + node.getNodePos().toShortString() + " " + node.getNodeState()), false);
        return 1;
    }

    private static int debugReactor(CommandSourceStack source)""")
    p.write_text(t, encoding="utf-8")
    print("debug network command added")


if __name__ == "__main__":
    main()
