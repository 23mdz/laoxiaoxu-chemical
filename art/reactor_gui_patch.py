"""Reactor GUI: BE sync fields, menu/screen registration, interaction, texture, lang, tests."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ------------------------------------------------------------- vessel BE
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")

    t = t.replace('''    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */''',
                  '''    /** Reaction progress 0..1 for the status screen. */
    public float getReactionProgress()
    {
        return engine.getProgress();
    }

    /** Active reaction id, or empty string. */
    public String getActiveReaction()
    {
        return engine.getActiveReaction() == null ? "" : engine.getActiveReaction();
    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */''')

    t = t.replace('''    private void updateTemperature()
    {
        double target = heatTarget();
        double temp = container.getTemperature();
        double next = temp + (target - temp) * 0.05;
        container.setTemperature(Math.abs(next - target) < 0.5 ? target : next);
    }''','''    private void updateTemperature()
    {
        double target = heatTarget();
        double temp = container.getTemperature();
        double next = temp + (target - temp) * 0.05;
        if (Math.abs(next - temp) > 0.05) markForSync();
        container.setTemperature(Math.abs(next - target) < 0.5 ? target : next);
    }''')

    t = t.replace('''        if (finished.isPresent())
        {
            level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 1.2, worldPosition.getZ() + 0.5, 0, 0.2, 0);
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }''','''        if (finished.isPresent())
        {
            level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 1.2, worldPosition.getZ() + 0.5, 0, 0.2, 0);
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
        if (!engine.getActiveReaction().isEmpty()) markForSync();''')

    t = t.replace('''        tag.put("attachments", list);
        return tag;
    }''','''        tag.put("attachments", list);
        tag.putFloat("reactionProgress", engine.getProgress());
        tag.putString("activeReaction", engine.getActiveReaction() == null ? "" : engine.getActiveReaction());
        return tag;
    }''')
    p.write_text(t, encoding="utf-8")
    print("vessel BE sync fields added")

    # ---------------------------------------------------------- registries
    p = SRC / "ChemicalRegistries.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.MachineSettingsMenu>> MACHINE_SETTINGS_MENU;''',
                  '''    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.MachineSettingsMenu>> MACHINE_SETTINGS_MENU;
    /** Read-only reactor status menu. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.ReactorMenu>> REACTOR_MENU;''')
    p.write_text(t, encoding="utf-8")
    print("REACTOR_MENU field added")

    # -------------------------------------------------------------- ChemicalMod
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    ChemicalRegistries.FORMULA_MENU = ChemicalRegistries.MENUS.register("formula",''',
                  '''    ChemicalRegistries.REACTOR_MENU = ChemicalRegistries.MENUS.register("reactor",
            () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                    com.chemical.menu.ReactorMenu::fromBuffer));

    ChemicalRegistries.FORMULA_MENU = ChemicalRegistries.MENUS.register("formula",''')
    t = t.replace('''            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.MACHINE_SETTINGS_MENU.get(),
                    com.chemical.client.MachineSettingsScreen::new);''',
                  '''            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.MACHINE_SETTINGS_MENU.get(),
                    com.chemical.client.MachineSettingsScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.REACTOR_MENU.get(),
                    com.chemical.client.ReactorScreen::new);''')
    p.write_text(t, encoding="utf-8")
    print("ChemicalMod menu/screen registered")

    # ------------------------------------------------------------ interaction
    p = SRC / "interaction" / "VesselInteractions.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        result = transfer(level, pos, player, vessel, held, heldContainer);
        if (result != null) return result;
        result = measure(level, player, vessel, held);
        // right-clicking with an unrelated item must be a no-op, not null
        return result != null ? result : InteractionResult.PASS;''','''        result = transfer(level, pos, player, vessel, held, heldContainer);
        if (result != null) return result;
        result = openStatus(level, pos, player, vessel, held);
        // right-clicking with an unrelated item must be a no-op, not null
        return result != null ? result : InteractionResult.PASS;''')

    start = t.index("    /** Empty hand: report the vessel state. */")
    end = t.index("    /** Notifies clients about a changed vessel (contents render + tooltips). */")
    t = t[:start] + '''    /** Empty hand (not sneaking): open the reactor status screen. */
    private static InteractionResult openStatus(Level level, BlockPos pos, Player player,
                                                VesselBlockEntity vessel, ItemStack held)
    {
        if (!held.isEmpty()) return null;
        if (!level.isClientSide && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
        {
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.ReactorMenu(id, inv, pos),
                            Component.translatable("chemical.reactor.title")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

''' + t[end:]
    p.write_text(t, encoding="utf-8")
    print("interaction opens reactor screen")

    # ------------------------------------------------------------ world test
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
