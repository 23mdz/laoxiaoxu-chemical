"""Machine settings feature: registries, menu, network, vessel integration, lang, tests."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def patch(path: Path, old: str, new: str, required: bool = True) -> None:
    text = path.read_text(encoding="utf-8")
    if old not in text:
        if required:
            raise SystemExit(f"anchor not found in {path}: {old[:80]}")
        return
    path.write_text(text.replace(old, new), encoding="utf-8")


def main() -> None:
    # ------------------------------------------------------------------ blocks
    p = SRC / "block" / "HeatingMantleBlock.java"
    t = p.read_text(encoding="utf-8")
    if "import net.minecraft.world.level.block.Block;" not in t:
        t = t.replace("import net.minecraft.world.level.block.BaseEntityBlock;",
                      "import net.minecraft.world.level.block.BaseEntityBlock;\nimport net.minecraft.world.level.block.Block;")
        p.write_text(t, encoding="utf-8")
        print("mantle: Block import")

    (SRC / "block" / "MagneticStirrerBlock.java").write_text('''package com.chemical.block;

import com.chemical.blockentity.MachineSettingsBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * Magnetic stirring hotplate: stirs the vessel above it at the RPM chosen in
 * its settings screen and heats it to the chosen temperature.
 */
public class MagneticStirrerBlock extends BaseEntityBlock
{
    public MagneticStirrerBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new MachineSettingsBlockEntity(pos, state);
    }

    /** Block items (pipes, vessels, ...) must be placeable against the machine. */
    public static boolean shouldOpen(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldOpen(player.getItemInHand(hand)))
            return InteractionResult.PASS;
        if (!level.isClientSide && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
        {
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.MachineSettingsMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.machine.title")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
''', encoding="utf-8")
    print("stirrer block rewritten")

    # -------------------------------------------------------------- registries
    p = SRC / "ChemicalRegistries.java"
    patch(p,
          "    /** Pump block positions for the block entity type. */",
          "    /** Heating mantle / magnetic stirrer blocks (one shared settings BE). */\n"
          "    public static final java.util.List<RegistryObject<Block>> MACHINE_BLOCKS = new java.util.ArrayList<>();\n"
          "    /** Settings menu of the bench machines. */\n"
          "    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.MachineSettingsMenu>> MACHINE_SETTINGS_MENU;\n"
          "    /** Pump block positions for the block entity type. */")
    p = SRC / "ChemicalRegistries.java"
    patch(p,
          "    /** Pump block entity type; assigned during mod construction. */",
          "    /** Settings block entity of the mantle / stirring hotplate. */\n"
          "    public static RegistryObject<BlockEntityType<com.chemical.blockentity.MachineSettingsBlockEntity>> MACHINE_SETTINGS_BLOCK_ENTITY;\n"
          "    /** Pump block entity type; assigned during mod construction. */")

    # machine branches must keep the block reference for the BE type
    p = SRC / "ChemicalRegistries.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        else if (t.hasFlag("MANTLE"))
        {
            RegistryObject<Item> item = registerBlockWithItem(t.id(), () -> new com.chemical.block.HeatingMantleBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            BLOCK_APPARATUS_ITEMS.put(t.id(), item);
        }
        else if (t.hasFlag("STIRRER"))
        {
            RegistryObject<Item> item = registerBlockWithItem(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            BLOCK_APPARATUS_ITEMS.put(t.id(), item);
        }''','''        else if (t.hasFlag("MANTLE"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.HeatingMantleBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else if (t.hasFlag("STIRRER"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }''')
    p.write_text(t, encoding="utf-8")
    print("registries patched")

    # ----------------------------------------------------------------- ChemicalMod
    p = SRC / "ChemicalMod.java"
    patch(p,
          '    ChemicalRegistries.FORMULA_MENU = ChemicalRegistries.MENUS.register("formula",',
          '''    ChemicalRegistries.MACHINE_SETTINGS_MENU = ChemicalRegistries.MENUS.register("machine_settings",
            () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                    com.chemical.menu.MachineSettingsMenu::fromBuffer));

    ChemicalRegistries.FORMULA_MENU = ChemicalRegistries.MENUS.register("formula",''')
    patch(p,
          '''    ChemicalRegistries.PUMP_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pump",''',
          '''    ChemicalRegistries.MACHINE_SETTINGS_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("machine_settings",
            () -> BlockEntityType.Builder.of(com.chemical.blockentity.MachineSettingsBlockEntity::new,
                    ChemicalRegistries.MACHINE_BLOCKS.stream()
                            .map(RegistryObject::get).toArray(Block[]::new)).build(null));

    ChemicalRegistries.PUMP_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pump",''')
    patch(p,
          '''            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.FORMULA_MENU.get(), com.chemical.client.FormulaScreen::new);''',
          '''            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.FORMULA_MENU.get(), com.chemical.client.FormulaScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.MACHINE_SETTINGS_MENU.get(),
                    com.chemical.client.MachineSettingsScreen::new);''')
    print("ChemicalMod patched")

    # ------------------------------------------------------------------- network
    p = SRC / "network" / "ChemicalNetwork.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace(
        "        CHANNEL.registerMessage(0, FormulaC2S.class, FormulaC2S::encode, FormulaC2S::decode, FormulaC2S::handle);",
        "        CHANNEL.registerMessage(0, FormulaC2S.class, FormulaC2S::encode, FormulaC2S::decode, FormulaC2S::handle);\n"
        "        CHANNEL.registerMessage(1, MachineSettingsC2S.class, MachineSettingsC2S::encode,\n"
        "                MachineSettingsC2S::decode, MachineSettingsC2S::handle);")
    t = t.replace(
        "    public static void sendFormula(BlockPos pos, String formula, double purityPercent)",
        '''    public static void sendMachineSettings(BlockPos pos, double temperature, int rpm)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new MachineSettingsC2S(pos, temperature, rpm));
    }

    public static void sendFormula(BlockPos pos, String formula, double purityPercent)''')
    t = t.rstrip()
    assert t.endswith("}")
    t = t[:-1] + '''
    /** Client -> server: new temperature / RPM for a bench machine. */
    public record MachineSettingsC2S(BlockPos pos, double temperature, int rpm)
    {
        public static void encode(MachineSettingsC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeDouble(msg.temperature);
            buf.writeInt(msg.rpm);
        }

        public static MachineSettingsC2S decode(FriendlyByteBuf buf)
        {
            return new MachineSettingsC2S(buf.readBlockPos(), buf.readDouble(), buf.readInt());
        }

        public static void handle(MachineSettingsC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64)
                    return;
                if (player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.MachineSettingsBlockEntity machine)
                {
                    machine.setTargetTemperature(msg.temperature);
                    machine.setRpm(msg.rpm);
                }
            });
            context.setPacketHandled(true);
        }
    }
}
'''
    p.write_text(t, encoding="utf-8")
    print("network patched")

    # ------------------------------------------------------------------- vessel
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    /** Drives the temperature towards the current heat target. */
    private void updateTemperature()
    {
        boolean heated = hasHeatSource();
        double target = heated ? HEATING_TEMPERATURE : ROOM_TEMPERATURE;
        double temp = container.getTemperature();
        double next = temp + (target - temp) * 0.05;
        container.setTemperature(Math.abs(next - target) < 0.5 ? target : next);
    }''','''    /** Drives the temperature towards the current heat target. */
    private void updateTemperature()
    {
        double target = heatTarget();
        double temp = container.getTemperature();
        double next = temp + (target - temp) * 0.05;
        container.setTemperature(Math.abs(next - target) < 0.5 ? target : next);
    }

    /** Target temperature: machine setting below, alcohol lamp, or ambient. */
    private double heatTarget()
    {
        if (level != null)
        {
            var machine = com.chemical.blockentity.MachineSettingsBlockEntity
                    .below(level, worldPosition);
            if (machine.isPresent() && machine.get().isHeating())
                return machine.get().getTargetTemperature();
        }
        return hasHeatSource() ? HEATING_TEMPERATURE : ROOM_TEMPERATURE;
    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */
    public int getStirRpm()
    {
        if (level == null) return 0;
        var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
        if (machine.isEmpty()) return 0;
        if (!(level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock)) return 0;
        return machine.get().getRpm();
    }

    /** True when the machine below actually stirs. */
    public boolean isStirredByMachine()
    {
        return getStirRpm() > 0;
    }''')
    t = t.replace('''    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (level.getBlockState(worldPosition.below()).getBlock() instanceof com.chemical.block.HeatingMantleBlock)
            return true;''','''    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (level.getBlockState(worldPosition.below()).getBlock() instanceof com.chemical.block.HeatingMantleBlock)
        {
            var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
            return machine.isEmpty() || machine.get().isHeating();
        }''')
    p.write_text(t, encoding="utf-8")
    print("vessel patched")

    # -------------------------------------------------------------- reaction host
    p = SRC / "reaction" / "VesselReactionHost.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        if (flag.equals("HEATER"))
        {
            if (below.getBlock() instanceof HeatingMantleBlock) return true;''','''        if (flag.equals("HEATER"))
        {
            if (below.getBlock() instanceof HeatingMantleBlock)
                return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, getBlockPos())
                        .map(com.chemical.blockentity.MachineSettingsBlockEntity::isHeating).orElse(true);''')
    t = t.replace('''    @Override
    public boolean isStirring()
    {
        Level level = getLevel();
        return level != null
                && level.getBlockState(getBlockPos().below()).getBlock() instanceof MagneticStirrerBlock;
    }''','''    @Override
    public boolean isStirring()
    {
        return vessel.isStirredByMachine();
    }''')
    p.write_text(t, encoding="utf-8")
    print("reaction host patched")

    # ------------------------------------------------------------------ renderer
    p = SRC / "client" / "VesselBlockEntityRenderer.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        float time = be.getLevel() == null ? 0f : be.getLevel().getGameTime() + partialTick;
        for (String apparatusId : be.getAttachments())''','''        float time = be.getLevel() == null ? 0f : be.getLevel().getGameTime() + partialTick;
        int stirRpm = be.getStirRpm();
        float spinSpeed = stirRpm > 0 ? 6f + stirRpm * 0.03f : 0f;
        for (String apparatusId : be.getAttachments())''')
    t = t.replace('''            boolean spinning = kind == com.chemical.apparatus.AttachmentShape.Kind.STIR_ROD;''',
                  '''            boolean spinning = kind == com.chemical.apparatus.AttachmentShape.Kind.STIR_ROD
                    && spinSpeed > 0f;''')
    t = t.replace("pose.mulPose(Axis.YP.rotationDegrees(time * 22f));",
                  "pose.mulPose(Axis.YP.rotationDegrees(time * spinSpeed));")
    p.write_text(t, encoding="utf-8")
    print("renderer patched")


if __name__ == "__main__":
    main()
