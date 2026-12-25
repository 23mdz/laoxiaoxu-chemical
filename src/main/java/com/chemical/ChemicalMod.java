package com.chemical;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GlasswareItem;
import com.chemical.item.VesselItem;
import com.chemical.reaction.ReactionRegistry;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

/**
 * Chemical — Create-style laboratory glassware and chemistry mod for
 * Minecraft 1.20.1 / Forge. Substances, apparatus and reactions are
 * data-driven so other mods and data packs can extend, replace or remove
 * anything.
 */
@Mod(ChemicalMod.MODID)
public class ChemicalMod
{
    public static final String MODID = "chemical";
    public static final Logger LOGGER = LogUtils.getLogger();

    /** Hot-reloads every data table (substances, reactions and rule tables). */
    public static void reloadData()
    {
        com.chemical.reaction.OdeReactionAdapter.clearCache();
        com.chemical.apparatus.flowsheet.ThermoAdapters.clearCache();
        com.chemical.chemistry.SubstanceManager.reload();
        logElementProblems("content/data reload");
        com.chemical.reaction.ReactionRegistry.reload();
        com.chemical.chemistry.AzeotropeRegistry.reload();
        com.chemical.chemistry.PassivationRegistry.reload();
        com.chemical.chemistry.SolubilityRegistry.reload();
        com.chemical.chemistry.Indicators.reload();
        com.chemical.chemistry.SolubilityRules.reload();
        com.chemical.chemistry.DecompositionRegistry.reload();
        com.chemical.chemistry.AcidityRegistry.reload();
        com.chemical.chemistry.ThermoRegistry.reload();
        com.chemical.chemistry.ionic.IonicRegistry.loadBuiltin();
        com.chemical.chemistry.SafetyRegistry.reload();
        reloadMinerals("content/data reload");
        com.chemical.content.ContentPackLoader.loadAndApply();
        com.chemical.apparatus.ApparatusRegistry.reload();
        com.chemical.content.ContentPackLoader.loadAndApply();
        com.chemical.core.polymer.PolymerCatalog.reload();
        LOGGER.info("Chemical data tables reloaded: {} substances, {} reactions",
                com.chemical.chemistry.SubstanceManager.all().size(),
                com.chemical.reaction.ReactionRegistry.all().size());
    }

    public ChemicalMod(FMLJavaModLoadingContext context)
    {
        IEventBus bus = context.getModEventBus();

        // P3.7: common config of the world-gen resource density.
        context.registerConfig(net.minecraftforge.fml.config.ModConfig.Type.COMMON,
                com.chemical.block.WorldgenResourceConfig.SPEC);

        SubstanceManager.loadBuiltin();
        logElementProblems("startup");
        com.chemical.core.polymer.PolymerCatalog.loadBuiltin();
        ApparatusRegistry.loadBuiltin();
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
        com.chemical.apparatus.network.behavior.BuiltinBehaviors.registerAll();
        com.chemical.compat.CreateCompat.init();
        ReactionRegistry.loadBuiltin();
        com.chemical.chemistry.AzeotropeRegistry.loadBuiltin();
        com.chemical.chemistry.PassivationRegistry.loadBuiltin();
        com.chemical.chemistry.SolubilityRegistry.loadBuiltin();
        com.chemical.chemistry.Indicators.loadBuiltin();
        com.chemical.chemistry.SolubilityRules.loadBuiltin();
        com.chemical.chemistry.DecompositionRegistry.loadBuiltin();
        com.chemical.chemistry.AcidityRegistry.loadBuiltin();
        com.chemical.chemistry.ThermoRegistry.loadBuiltin();
        com.chemical.chemistry.ionic.IonicRegistry.loadBuiltin();
        com.chemical.chemistry.SafetyRegistry.loadBuiltin();
        logMineralProblems("startup", com.chemical.chemistry.Minerals.loadBuiltin());
        com.chemical.content.ContentPackLoader.loadAndApply();
        logContentProblems();

        // P3b-1: Forge registration uses the registration shell, not the active
        // catalog, so a disabled/deleted definition keeps its item/block ids.
        for (ApparatusType t : ApparatusRegistry.registrationCatalog())
            ChemicalRegistries.registerApparatus(t);
        ChemicalRegistries.registerGenericApparatus();
        ChemicalRegistries.registerMachines();
        ChemicalRegistries.registerContinuousProcess();
        ChemicalRegistries.registerResources();
        ChemicalRegistries.registerPolymerProducts();
        ChemicalRegistries.registerProducts();
        ChemicalRegistries.registerController();
        ChemicalRegistries.registerMultiblock();
        ChemicalRegistries.registerScorchedStone();
        ChemicalRegistries.registerHazards();

        ChemicalRegistries.MACHINE_SETTINGS_MENU = ChemicalRegistries.MENUS.register("machine_settings",
            () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                    com.chemical.menu.MachineSettingsMenu::fromBuffer));

    ChemicalRegistries.REACTOR_MENU = ChemicalRegistries.MENUS.register("reactor",
            () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                    com.chemical.menu.ReactorMenu::fromBuffer));

    ChemicalRegistries.STATUS_MENU = ChemicalRegistries.MENUS.register("status",
            () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                    com.chemical.menu.StatusMenu::fromBuffer));

        ChemicalRegistries.POUR_MENU = ChemicalRegistries.MENUS.register("pour",
                () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                        com.chemical.menu.PourMenu::fromBuffer));

        ChemicalRegistries.VARIANT_MENU = ChemicalRegistries.MENUS.register("apparatus_variant",
                () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                        com.chemical.menu.VariantMenu::fromBuffer));

        ChemicalRegistries.PROCESS_MENU = ChemicalRegistries.MENUS.register("process",
                () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                        com.chemical.menu.ProcessMenu::fromBuffer));

        ChemicalRegistries.CONTROLLER_MENU = ChemicalRegistries.MENUS.register("controller",
                () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                        com.chemical.menu.ControllerMenu::fromBuffer));

        ChemicalRegistries.MULTIBLOCK_MENU = ChemicalRegistries.MENUS.register("multiblock",
                () -> net.minecraftforge.common.extensions.IForgeMenuType.create(
                        com.chemical.menu.MultiblockMenu::fromBuffer));

        com.chemical.network.ChemicalNetwork.init();
        // P2b: optional guide channel + server progress listeners (ADR-001 D6).
        com.chemical.guide.GuideNetwork.init();
        com.chemical.guide.GuideServer.install();
        // P4b-2a: optional world-device action channel (ADR-001 D7, §9.4).
        com.chemical.world.network.WorldDeviceActionNetwork.init();

        // BE types resolve their block arrays lazily, at registration time
        ChemicalRegistries.VESSEL_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("vessel",
                () ->
                {
                    java.util.List<Block> blocks = new java.util.ArrayList<>(
                            ChemicalRegistries.VESSEL_BLOCKS.values().stream().map(RegistryObject::get).toList());
                    if (ChemicalRegistries.GENERIC_APPARATUS_BLOCK != null)
                        blocks.add(ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get());
                    return BlockEntityType.Builder.of(VesselBlockEntity::new,
                            blocks.toArray(Block[]::new)).build(null);
                });

        ChemicalRegistries.MACHINE_SETTINGS_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("machine_settings",
            () -> BlockEntityType.Builder.of(com.chemical.blockentity.MachineSettingsBlockEntity::new,
                    ChemicalRegistries.MACHINE_BLOCKS.stream()
                            .map(RegistryObject::get).toArray(Block[]::new)).build(null));

        ChemicalRegistries.COOLING_JACKET_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("cooling_jacket",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.CoolingJacketBlockEntity::new,
                        ChemicalRegistries.COOLING_JACKET_BLOCK.get()).build(null));

        ChemicalRegistries.PIPE_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pipe",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.PipeBlockEntity::new,
                        ChemicalRegistries.PIPE_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));

    ChemicalRegistries.PUMP_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pump",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.PumpBlockEntity::new,
                        ChemicalRegistries.PUMP_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));

        ChemicalRegistries.COMPRESSOR_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("compressor",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.CompressorBlockEntity::new,
                        ChemicalRegistries.COMPRESSOR_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));

        ChemicalRegistries.CONTINUOUS_PROCESS_BLOCK_ENTITY =
                ChemicalRegistries.BLOCK_ENTITIES.register("continuous_process",
                        () -> BlockEntityType.Builder.of(
                                com.chemical.blockentity.ContinuousProcessBlockEntity::new,
                                ChemicalRegistries.PROCESS_BLOCKS.stream()
                                        .map(RegistryObject::get).toArray(Block[]::new)).build(null));

        ChemicalRegistries.CONTROLLER_BLOCK_ENTITY =
                ChemicalRegistries.BLOCK_ENTITIES.register("controller",
                        () -> BlockEntityType.Builder.of(
                                com.chemical.blockentity.ControllerBlockEntity::new,
                                ChemicalRegistries.CONTROLLER_BLOCK.get()).build(null));

        ChemicalRegistries.MULTIBLOCK_CONTROLLER_BLOCK_ENTITY =
                ChemicalRegistries.BLOCK_ENTITIES.register(
                        com.chemical.block.MultiblockControllerBlock.ID,
                        () -> BlockEntityType.Builder.of(
                                com.chemical.blockentity.MultiblockControllerBlockEntity::new,
                                ChemicalRegistries.MULTIBLOCK_CONTROLLER_BLOCK.get()).build(null));

        // P4.1: the balance keeps the last weighing in a block entity. The block
        // itself has no ticker (readings are written on right-click only). A
        // content pack may remove the "balance" apparatus id, in which case no
        // balance block exists and there is nothing to attach the type to.
        if (ChemicalRegistries.BALANCE_BLOCK != null)
        {
            ChemicalRegistries.BALANCE_BLOCK_ENTITY =
                    ChemicalRegistries.BLOCK_ENTITIES.register("balance",
                            () -> BlockEntityType.Builder.of(
                                    com.chemical.blockentity.BalanceBlockEntity::new,
                                    ChemicalRegistries.BALANCE_BLOCK.get()).build(null));
        }

        registerCreativeTab();

        bus.addListener(this::clientSetup);
        bus.addListener(ChemicalMod::commonSetup);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::registerCommands);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onLevelTick);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onLevelUnload);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onPlayerLogout);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onServerStarted);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(this::onAddReloadListener);
        // P3b-5b: official loot-table entry gate (disabled chemical_official).
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.chemical.content.OfficialEntryGate::onLootTableLoad);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.chemical.apparatus.multiblock.MultiblockEvents::onBlockBreak);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.chemical.apparatus.multiblock.MultiblockEvents::onEntityPlace);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.chemical.apparatus.multiblock.MultiblockEvents::onExplosion);

        ChemicalRegistries.ITEMS.register(bus);
        ChemicalRegistries.BLOCKS.register(bus);
        ChemicalRegistries.BLOCK_ENTITIES.register(bus);
        ChemicalRegistries.ENTITIES.register(bus);
        ChemicalRegistries.MENUS.register(bus);
        ChemicalRegistries.TABS.register(bus);
        ChemicalRegistries.PLACEMENT_MODIFIER_TYPES.register(bus);
        ChemicalRegistries.SOUND_EVENTS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(ChemicalMod::onMissingMappings);

        LOGGER.info("Chemical ready: {} substances, {} apparatus pieces, {} reactions",
                SubstanceManager.all().size(), ApparatusRegistry.all().size(), ReactionRegistry.all().size());
        LOGGER.info("Chemistry rules: {} azeotropes, {} passivation, {} solubility entries, {} indicators, {} solubility rules, {} decomposition rules, {} acidity entries, {} thermo entries, pressure limit {}",
                com.chemical.chemistry.AzeotropeRegistry.all().size(),
                com.chemical.chemistry.PassivationRegistry.all().size(),
                com.chemical.chemistry.SolubilityRegistry.all().size(),
                com.chemical.chemistry.Indicators.all().size(),
                com.chemical.chemistry.SolubilityRules.all().size(),
                com.chemical.chemistry.DecompositionRegistry.all().size(),
                com.chemical.chemistry.AcidityRegistry.all().size(),
                com.chemical.chemistry.ThermoRegistry.entries().size(),
                String.format("%.0f kPa", com.chemical.chemistry.SafetyRegistry.pressureLimitKpa()));
    }

    private void clientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event)
    {
        if (System.getenv("CHEMICAL_SELFTEST") != null)
        {
            event.enqueueWork(com.chemical.client.ClientRenderSelfTest::run);
        }

        event.enqueueWork(() ->
        {
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.MACHINE_SETTINGS_MENU.get(),
                    com.chemical.client.MachineSettingsScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.REACTOR_MENU.get(),
                    com.chemical.client.ReactorScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.STATUS_MENU.get(),
                    com.chemical.client.StatusScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.POUR_MENU.get(),
                    com.chemical.client.PourScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.VARIANT_MENU.get(),
                    com.chemical.client.VariantScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.PROCESS_MENU.get(),
                    com.chemical.client.ProcessScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.CONTROLLER_MENU.get(),
                    com.chemical.client.ControllerScreen::new);
            net.minecraft.client.gui.screens.MenuScreens.register(
                    ChemicalRegistries.MULTIBLOCK_MENU.get(),
                    com.chemical.client.MultiblockScreen::new);
            net.minecraft.client.renderer.blockentity.BlockEntityRenderers.register(
                    ChemicalRegistries.VESSEL_BLOCK_ENTITY.get(),
                    com.chemical.client.VesselBlockEntityRenderer::new);
            net.minecraft.client.renderer.blockentity.BlockEntityRenderers.register(
                    ChemicalRegistries.PUMP_BLOCK_ENTITY.get(),
                    com.chemical.client.PumpBlockEntityRenderer::new);
            // V11-01: working animations + status lamp for the continuous
            // process line (compressor, absorber, separator, electrolyser,
            // roaster, distillation column, CSTR, ...).
            net.minecraft.client.renderer.blockentity.BlockEntityRenderers.register(
                    ChemicalRegistries.CONTINUOUS_PROCESS_BLOCK_ENTITY.get(),
                    com.chemical.client.ContinuousProcessBlockEntityRenderer::new);
            // V11-01: coolant column + status lamp on the cooling jacket.
            net.minecraft.client.renderer.blockentity.BlockEntityRenderers.register(
                    ChemicalRegistries.COOLING_JACKET_BLOCK_ENTITY.get(),
                    com.chemical.client.CoolingJacketBlockEntityRenderer::new);
            // V11.1: the pipe wall is transparent, so its block entity renderer
            // paints the liquid column and bubbles behind it.
            net.minecraft.client.renderer.blockentity.BlockEntityRenderers.register(
                    ChemicalRegistries.PIPE_BLOCK_ENTITY.get(),
                    com.chemical.client.PipeBlockEntityRenderer::new);
            // V11.1: both pipe-family blocks (connecting_tube, connector) share
            // the glass models; they must render in the translucent pass.
            for (var pipeBlock : ChemicalRegistries.PIPE_BLOCKS)
                net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                        pipeBlock.get(), net.minecraft.client.renderer.RenderType.translucent());
            // P3.4: the thrown reagent bottle renderer is registered from the
            // client-only ThrowableVesselRenderers subscriber (dist-safe).
            // P1.4b: item-model predicate that swaps a family item to its variant model
            com.chemical.client.ApparatusVariantModels.register();
            // transparent thin-glass silhouettes
            for (var block : ChemicalRegistries.VESSEL_BLOCKS.values())
                net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                        block.get(), net.minecraft.client.renderer.RenderType.cutout());
            // the distillation sight glass is a cutout texture, not an opaque cube
            var distillationItem = ChemicalRegistries.PROCESS_ITEMS.get("distillation_column");
            if (distillationItem != null && distillationItem.get() instanceof net.minecraft.world.item.BlockItem distillation)
                net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                        distillation.getBlock(), net.minecraft.client.renderer.RenderType.cutout());
            // the cooling jacket and the generic runtime apparatus also use the
            // transparent glass texture, otherwise they render as opaque cubes
            if (ChemicalRegistries.COOLING_JACKET_BLOCK != null)
                net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                        ChemicalRegistries.COOLING_JACKET_BLOCK.get(),
                        net.minecraft.client.renderer.RenderType.cutout());
            if (ChemicalRegistries.GENERIC_APPARATUS_BLOCK != null)
                net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                        ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get(),
                        net.minecraft.client.renderer.RenderType.cutout());
            // P2-F: client tick hook for the lab manual preview hologram
            com.chemical.client.GuideScreen.installHologramTicker();
            // P2.9: world-in gauge readout on the crosshair (client-only, read-only)
            com.chemical.client.GaugeOverlay.install();
        });
    }

    /**
     * P4b-1: bind declared world devices after the Forge registries freeze and
     * before any world tick. Add-ons declare their world devices during mod
     * construction (the declaration phase); failing devices stay unavailable
     * and never crash the game.
     */
    private static void commonSetup(FMLCommonSetupEvent event)
    {
        event.enqueueWork(ChemicalMod::bindWorldDevices);
    }

    private static void bindWorldDevices()
    {
        com.chemical.world.api.WorldDeviceRegistry.BindReport report =
                com.chemical.world.api.WorldDevices.bind(
                        com.chemical.world.api.ForgeWorldDeviceBindingProbe.INSTANCE);
        for (com.chemical.world.api.WorldDeviceRegistry.Entry entry : report.entries())
        {
            if (!entry.bound())
            {
                LOGGER.warn("World device {} unavailable: {} ({})",
                        entry.id(), entry.failure(), entry.failureMessage());
            }
        }
        if (report.bound() > 0 || report.unavailable() > 0)
        {
            LOGGER.info("World devices bound: {}, unavailable: {}",
                    report.bound(), report.unavailable());
        }
    }

    /** Runs the reference validator once after loading and logs the result. */
    private static void logContentProblems()
    {
        var problems = com.chemical.content.ReferenceValidator.validate();
        if (problems.isEmpty())
        {
            LOGGER.info("Content reference check: ok");
            return;
        }
        LOGGER.warn("Content reference check: {} problem(s)", problems.size());
        for (String problem : problems) LOGGER.warn("  {}", problem);
    }

    /** Drives the apparatus-network scheduler once per server level tick. */
    private void onLevelTick(net.minecraftforge.event.TickEvent.LevelTickEvent event)
    {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        if (event.level.isClientSide) return;
        com.chemical.apparatus.network.NetworkScheduler.tick(event.level);
        if (event.level instanceof net.minecraft.server.level.ServerLevel serverLevel)
            com.chemical.telemetry.TrendService.tick(serverLevel);
    }

    /** Drops per-level network state on unload so old levels can be collected. */
    private void onLevelUnload(net.minecraftforge.event.level.LevelEvent.Unload event)
    {
        if (event.getLevel() instanceof net.minecraft.world.level.Level level)
        {
            com.chemical.apparatus.network.NetworkScheduler.unload(level);
            com.chemical.telemetry.TrendService.unload(level);
        }
    }

    /** Releases the player's trend subscription on logout (the menu may never close). */
    private void onPlayerLogout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event)
    {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        for (com.chemical.telemetry.TrendService service
                : com.chemical.telemetry.TrendService.services())
            service.unsubscribe(player);
    }

    private void registerCommands(net.minecraftforge.event.RegisterCommandsEvent event)
    {
        com.chemical.command.ChemicalCommands.register(event.getDispatcher());
    }

    /**
     * Reloads the mineral catalogue and logs its diagnostics. Called by the
     * server resource reload and by {@link #reloadData()} (content-pack reload).
     * The block/item ids are taken from the live registries so unknown
     * references in the mineral data are reported instead of being silent.
     */
    public static void reloadMinerals(String reason)
    {
        logMineralProblems(reason, com.chemical.chemistry.Minerals.reload(
                com.chemical.chemistry.MineralReloadListener.knownReferences()));
    }

    private static void logMineralProblems(String reason,
                                           com.chemical.chemistry.Minerals.LoadResult result)
    {
        if (!result.errors().isEmpty())
        {
            LOGGER.error("Mineral data ({}) reported {} error(s)", reason, result.errors().size());
            for (String error : result.errors())
                LOGGER.error("  mineral: {}", error);
        }
        for (String warning : result.warnings())
            LOGGER.warn("  mineral: {}", warning);
        long ores = result.minerals().values().stream()
                .filter(com.chemical.chemistry.Minerals.Mineral::isOre).count();
        LOGGER.info("Mineral catalogue ({}): {} row(s), {} ore(s), {} error(s), {} warning(s)",
                reason, result.minerals().size(), ores,
                result.errors().size(), result.warnings().size());
    }

    /**
     * V14 element fix: the adapter's load report used to be discarded, so a
     * missing element table (Forge {@code union:} resources) silently left the
     * substance count at 208. Log every error once and always print one line
     * with the counts so startup evidence is visible in the client log.
     */
    private static void logElementProblems(String reason)
    {
        com.chemical.chemistry.ElementRegistry.LoadReport elements =
                com.chemical.chemistry.ElementRegistry.lastLoadReport();
        com.chemical.chemistry.SubstanceLayersRegistry.LoadReport layers =
                com.chemical.chemistry.SubstanceLayersRegistry.lastLoadReport();
        com.chemical.chemistry.ElementSubstances.LoadReport substances =
                com.chemical.chemistry.ElementSubstances.lastLoadReport();

        java.util.List<String> errors = new java.util.ArrayList<>();
        for (java.util.List<String> report : java.util.List.of(
                elements.errors(), layers.errors(), substances.errors()))
            for (String error : report)
                if (!errors.contains(error)) errors.add(error);

        if (!errors.isEmpty())
        {
            LOGGER.error("Element data ({}) reported {} error(s)", reason, errors.size());
            for (String error : errors)
                LOGGER.error("  element: {}", error);
        }
        if (substances.skipped() > 0)
            LOGGER.warn("Element data ({}): {} record(s) skipped because an authored substance owns the id",
                    reason, substances.skipped());
        LOGGER.info("Element data ({}): {} elements, {} elemental substances ({} explicit, {} generated), {} registered, {} skipped, {} error(s)",
                reason, elements.elements(), substances.substances(), substances.explicitSubstances(),
                substances.generatedSubstances(), substances.registered(), substances.skipped(),
                errors.size());
    }

    private void onAddReloadListener(net.minecraftforge.event.AddReloadListenerEvent event)
    {
        event.addListener(new com.chemical.chemistry.MineralReloadListener());
        event.addListener(new com.chemical.apparatus.multiblock.MultiblockReloadListener());
        // P3b-5b: appended after the vanilla listeners, so it filters the
        // freshly loaded RecipeManager after recipes have been applied.
        event.addListener(com.chemical.content.OfficialEntryGate.newRecipeReloadListener(
                event.getServerResources().getRecipeManager()));
    }

    private void onServerStarted(net.minecraftforge.event.server.ServerStartedEvent event)
    {
        // The self-test lives in the optional selftest source set (P7-DEBUG);
        // this hook is the only production reference to it.
        com.chemical.selftest.SelfTestHooks.runIfEnabled(event.getServer());
    }

    /** Drops the removed formula generator from old saves instead of leaving missing registry ids. */
    private static void onMissingMappings(net.minecraftforge.registries.MissingMappingsEvent event)
    {
        for (var mapping : event.getMappings(net.minecraft.core.registries.Registries.BLOCK, MODID))
            if (mapping.getKey().getPath().equals("formula_block"))
                mapping.remap(net.minecraft.world.level.block.Blocks.AIR);
        for (var mapping : event.getMappings(net.minecraft.core.registries.Registries.ITEM, MODID))
            if (mapping.getKey().getPath().equals("formula_block"))
                mapping.remap(net.minecraft.world.item.Items.AIR);
    }

    private void registerCreativeTab()
    {
        ChemicalRegistries.TABS.register("main", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.chemical"))
                .icon(() ->
                {
                    if (ApparatusRegistry.get("reagent_bottle").isPresent())
                    {
                        Item icon = ChemicalRegistries.apparatusItem("reagent_bottle");
                        if (icon != null) return GlasswareItem.createStack("reagent_bottle", 500);
                    }
                    return new ItemStack(Items.GLASS_BOTTLE);
                })
                .displayItems((params, output) ->
                {
                    for (ApparatusType t : ApparatusRegistry.sorted())
                    {
                        Item item = ChemicalRegistries.apparatusItem(t.id());
                        if (item == null) continue;
                        if (ChemicalRegistries.VESSEL_ITEMS.containsKey(t.id()))
                        {
                            for (int cap : t.allCapacities())
                                output.accept(VesselItem.createStack(t.id(), cap));
                        }
                        else if (ChemicalRegistries.GLASSWARE.containsKey(t.id()))
                        {
                            for (int cap : t.allCapacities())
                                output.accept(GlasswareItem.createStack(t.id(), cap));
                        }
                        else if (item instanceof com.chemical.item.GenericApparatusItem)
                        {
                            for (int cap : t.allCapacities())
                                output.accept(com.chemical.ChemicalRegistries.apparatusStack(t.id(), cap));
                        }
                        else
                        {
                            output.accept(new ItemStack(item));
                        }
                    }
            ChemicalRegistries.ITEMS.getEntries().forEach(entry ->
                    {
                        String path = entry.getId().getPath();
                        if (path.equals("cooling_jacket") || path.equals("config_wand")
                                || path.equals("lab_manual") || path.equals("protective_coating")
                                || path.equals("incident_report"))
                            output.accept(new ItemStack(entry.get()));
                    });
            // P3.4 continuous process blocks (CSTR / flash / HX / tank / heater)
            for (var entry : ChemicalRegistries.PROCESS_ITEMS.values())
                if (entry.isPresent()) output.accept(new ItemStack(entry.get()));
            // P3.5 puddle block item (creative preview / model audit)
            if (ChemicalRegistries.PUDDLE_ITEM != null && ChemicalRegistries.PUDDLE_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.PUDDLE_ITEM.get()));
            // P3.7 world resources: ore blocks, then the raw / refined materials
            for (var entry : ChemicalRegistries.RESOURCE_ITEMS)
                if (entry.isPresent()) output.accept(new ItemStack(entry.get()));
            // P3.7 polymer products: sheet / pipe / fibre / adhesive / coating /
            // filter / grease / fuel / waste + the insulation building block
            for (var entry : ChemicalRegistries.POLYMER_ITEMS)
                if (entry.isPresent()) output.accept(new ItemStack(entry.get()));
            // P5.1/P5.2 product exit: fertilizer and dynamite
            for (var entry : ChemicalRegistries.PRODUCT_ITEMS)
                if (entry.isPresent()) output.accept(new ItemStack(entry.get()));
            // P3.8 process controller
            if (ChemicalRegistries.CONTROLLER_ITEM != null
                    && ChemicalRegistries.CONTROLLER_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.CONTROLLER_ITEM.get()));
            // V9-a multiblock controller
            if (ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM != null
                    && ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.get()));
            // P2.5: the breakable block an accident leaves behind
            if (ChemicalRegistries.SCORCHED_STONE_ITEM != null
                    && ChemicalRegistries.SCORCHED_STONE_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.SCORCHED_STONE_ITEM.get()));
            // V7.5: solid compactor machine and its compressed block product
            if (ChemicalRegistries.COMPACTOR_ITEM != null
                    && ChemicalRegistries.COMPACTOR_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.COMPACTOR_ITEM.get()));
            if (ChemicalRegistries.COMPRESSED_BLOCK_ITEM != null
                    && ChemicalRegistries.COMPRESSED_BLOCK_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.COMPRESSED_BLOCK_ITEM.get()));
            // V7.6b: the placeable gas tank
            if (ChemicalRegistries.GAS_TANK_ITEM != null
                    && ChemicalRegistries.GAS_TANK_ITEM.isPresent())
                output.accept(new ItemStack(ChemicalRegistries.GAS_TANK_ITEM.get()));
                })
                .build());
    }
}
