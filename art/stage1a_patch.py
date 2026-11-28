"""Stage 1a: runtime apparatus (generic block/item, behaviors field, reload, give command)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def patch(path: Path, pairs) -> None:
    t = path.read_text(encoding="utf-8")
    for old, new in pairs:
        if old not in t:
            raise SystemExit(f"anchor missing in {path.name}: {old[:90]}")
        t = t.replace(old, new, 1)
    path.write_text(t, encoding="utf-8")


def main() -> None:
    # ---------------------------------------------------- ApparatusType.behaviors
    p = SRC / "apparatus" / "ApparatusType.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        double condensingEfficiency,
        PortType portType
)""", """        double condensingEfficiency,
        PortType portType,
        List<String> behaviors
)""")
    p.write_text(t, encoding="utf-8")
    print("ApparatusType.behaviors added")

    p = SRC / "apparatus" / "ApparatusRegistry.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        PortType portType = o.has("port_type") ? PortType.parse(o.get("port_type").getAsString())
                : PortType.defaultFor(shape);
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt,
                condensingEfficiency, portType);""",
                 """        PortType portType = o.has("port_type") ? PortType.parse(o.get("port_type").getAsString())
                : PortType.defaultFor(shape);
        List<String> behaviors = new ArrayList<>();
        if (o.has("behaviors")) o.getAsJsonArray("behaviors").forEach(b -> behaviors.add(b.getAsString()));
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt,
                condensingEfficiency, portType, List.copyOf(behaviors));""")
    t = t.replace("""    public static Optional<ApparatusType> get(String id)""",
                 """    /** Reloads the apparatus table from disk (blocks/items stay frozen). */
    public static synchronized void reload()
    {
        TYPES.clear();
        builtinLoaded = false;
        loadBuiltin();
        com.chemical.apparatus.PortRegistry.rebuildFromApparatus();
    }

    public static Optional<ApparatusType> get(String id)""")
    p.write_text(t, encoding="utf-8")
    print("ApparatusRegistry parses behaviors + reload()")

    # ---------------------------------------------------- makeStack carries the id
    p = SRC / "util" / "ContainerItemBehavior.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        stack.getTag().put("container", container);
        return stack;""", """        stack.getTag().put("container", container);
        // runtime apparatus items carry their id in NBT (per-id items ignore it)
        stack.getTag().putString("apparatus", apparatusId);
        return stack;""")
    p.write_text(t, encoding="utf-8")
    print("makeStack writes the apparatus id")

    # ---------------------------------------------------- registries: generic block/item
    p = SRC / "ChemicalRegistries.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    /** Apparatus id -> plain machine/pipe block items (PIPE/PUMP/MANTLE/STIRRER). */""",
                 """    /** One block/item pair for apparatus defined at runtime (data packs). */
    public static RegistryObject<Block> GENERIC_APPARATUS_BLOCK;
    public static RegistryObject<Item> GENERIC_APPARATUS_ITEM;

    /** Apparatus id -> plain machine/pipe block items (PIPE/PUMP/MANTLE/STIRRER). */""")
    t = t.replace("""    public static Item apparatusItem(String apparatusId)
    {""", """    /** Registers the single generic apparatus block + item (once, at startup). */
    public static void registerGenericApparatus()
    {
        if (GENERIC_APPARATUS_BLOCK != null) return;
        GENERIC_APPARATUS_BLOCK = BLOCKS.register("apparatus",
                () -> new com.chemical.block.GenericApparatusBlock(
                        net.minecraft.world.level.block.Block.Properties.of()
                                .strength(0.6f)
                                .sound(net.minecraft.world.level.block.SoundType.GLASS)
                                .noOcclusion()));
        GENERIC_APPARATUS_ITEM = ITEMS.register("apparatus",
                () -> new com.chemical.item.GenericApparatusItem(GENERIC_APPARATUS_BLOCK.get()));
    }

    /** True when an apparatus can use the generic block/item path. */
    public static boolean usesGenericBlock(com.chemical.apparatus.ApparatusType type)
    {
        return type.hasFlag("PLACEABLE") && type.defaultCapacity() > 0
                && !type.hasFlag("MANTLE") && !type.hasFlag("STIRRER")
                && !type.hasFlag("PUMP") && !type.hasFlag("PIPE") && !type.hasFlag("COMPRESSOR");
    }

    /** Item stack for an apparatus: per-id item when registered, generic otherwise. */
    public static net.minecraft.world.item.ItemStack apparatusStack(String apparatusId, int capacity)
    {
        Item item = apparatusItem(apparatusId);
        if (item == null) return net.minecraft.world.item.ItemStack.EMPTY;
        if (item instanceof com.chemical.item.GenericApparatusItem)
            return com.chemical.item.GenericApparatusItem.createStack(apparatusId, capacity);
        return com.chemical.util.ContainerItemBehavior.makeStack(apparatusId, capacity);
    }

    public static Item apparatusItem(String apparatusId)
    {""")
    t = t.replace("""        RegistryObject<Item> ro = GLASSWARE.get(apparatusId);
        if (ro == null) ro = VESSEL_ITEMS.get(apparatusId);""",
                 """        RegistryObject<Item> ro = GLASSWARE.get(apparatusId);
        if (ro == null) ro = VESSEL_ITEMS.get(apparatusId);
        if (ro == null)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(apparatusId);
            if (type.isPresent() && GENERIC_APPARATUS_ITEM != null && usesGenericBlock(type.get()))
                return GENERIC_APPARATUS_ITEM.get();
        }""")
    p.write_text(t, encoding="utf-8")
    print("generic apparatus block/item + stack helper registered")

    # ---------------------------------------------------- vessel BE adopts generic id
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        if (stack.getItem() instanceof com.chemical.item.VesselItem vi)
            apparatusId = vi.getApparatusId();""",
                 """        if (stack.getItem() instanceof com.chemical.item.VesselItem vi)
            apparatusId = vi.getApparatusId();
        else if (stack.getItem() instanceof com.chemical.item.GenericApparatusItem)
            apparatusId = com.chemical.item.GenericApparatusItem.idOf(stack);""")
    t = t.replace("""        stack.getOrCreateTag().put("container", container.serializeNBT());""",
                 """        stack.getOrCreateTag().put("container", container.serializeNBT());
        stack.getOrCreateTag().putString("apparatus", apparatusId);""")
    p.write_text(t, encoding="utf-8")
    print("vessel BE round-trips the runtime apparatus id")

    # ---------------------------------------------------- ChemicalMod wiring
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        for (ApparatusType t : ApparatusRegistry.sorted())
            ChemicalRegistries.registerApparatus(t);""",
                 """        for (ApparatusType t : ApparatusRegistry.sorted())
            ChemicalRegistries.registerApparatus(t);
        ChemicalRegistries.registerGenericApparatus();""")
    t = t.replace("""                () -> BlockEntityType.Builder.of(VesselBlockEntity::new,
                        ChemicalRegistries.VESSEL_BLOCKS.values().stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));""",
                 """                () ->
                {
                    java.util.List<Block> blocks = new java.util.ArrayList<>(
                            ChemicalRegistries.VESSEL_BLOCKS.values().stream().map(RegistryObject::get).toList());
                    if (ChemicalRegistries.GENERIC_APPARATUS_BLOCK != null)
                        blocks.add(ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get());
                    return BlockEntityType.Builder.of(VesselBlockEntity::new,
                            blocks.toArray(Block[]::new)).build(null);
                });""")
    t = t.replace("""        LOGGER.info("Chemical data tables reloaded: {} substances, {} reactions",""",
                 """        com.chemical.apparatus.ApparatusRegistry.reload();
        com.chemical.content.ContentPackLoader.loadAndApply();
        LOGGER.info("Chemical data tables reloaded: {} substances, {} reactions",""")
    t = t.replace("""                        else
                        {
                            output.accept(new ItemStack(item));
                        }""",
                 """                        else if (item instanceof com.chemical.item.GenericApparatusItem)
                        {
                            for (int cap : t.allCapacities())
                                output.accept(com.chemical.ChemicalRegistries.apparatusStack(t.id(), cap));
                        }
                        else
                        {
                            output.accept(new ItemStack(item));
                        }""")
    p.write_text(t, encoding="utf-8")
    print("ChemicalMod: generic block BE type, reload, creative tab")

    # ---------------------------------------------------- give command
    p = SRC / "command" / "ChemicalCommands.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""                .then(Commands.literal("debug")""",
                 """                .then(Commands.literal("give")
                        .then(Commands.literal("apparatus")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> giveApparatus(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("debug")""")
    t = t.replace("""    private static int auditContent(CommandSourceStack source)""",
                 """    private static int giveApparatus(CommandSourceStack source, String id)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var type = com.chemical.apparatus.ApparatusRegistry.get(id);
        if (type.isEmpty())
        {
            source.sendFailure(Component.literal("unknown apparatus: " + id));
            return 0;
        }
        var stack = com.chemical.ChemicalRegistries.apparatusStack(id, type.get().defaultCapacity());
        if (stack.isEmpty())
        {
            source.sendFailure(Component.literal("apparatus has no item: " + id));
            return 0;
        }
        player.getInventory().add(stack);
        source.sendSuccess(() -> Component.literal("gave " + id), false);
        return 1;
    }

    private static int auditContent(CommandSourceStack source)""")
    p.write_text(t, encoding="utf-8")
    print("give apparatus command added")

    # ---------------------------------------------------- validator: behaviors
    p = SRC / "content" / "ReferenceValidator.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""            if (type.portType() == com.chemical.apparatus.PortType.NONE)
                problems.add("apparatus " + type.id() + " has port_type NONE");""",
                 """            if (type.portType() == com.chemical.apparatus.PortType.NONE)
                problems.add("apparatus " + type.id() + " has port_type NONE");
            for (String behavior : type.behaviors())
                if (!com.chemical.apparatus.ApparatusBehaviors.known().contains(behavior))
                    problems.add("apparatus " + type.id() + " declares unknown behavior '" + behavior + "'");""")
    p.write_text(t, encoding="utf-8")
    print("validator checks behaviors")

    # ---------------------------------------------------- self-test
    p = SRC / "debug" / "NetworkSelfTest.java"
    t = p.read_text(encoding="utf-8")
    if "dynamicApparatus" not in t:
        t = t.replace("            portMating();", "            portMating();\n            dynamicApparatus();")
        t = t.replace("    private static void portMating()", """    private static void dynamicApparatus()
    {
        var type = new com.chemical.apparatus.ApparatusType("test_dynamic_vessel", "Test", "Test",
                "beaker", 750, java.util.List.of(750), java.util.List.of("PLACEABLE", "REACTOR"),
                0xFFCFE9F5, "test", 1.0, com.chemical.apparatus.PortType.GROUND_JOINT,
                java.util.List.of("reactable"));
        com.chemical.apparatus.ApparatusRegistry.register(type);
        try
        {
            var item = ChemicalRegistries.apparatusItem("test_dynamic_vessel");
            check("runtime apparatus falls back to the generic item",
                    item instanceof com.chemical.item.GenericApparatusItem);
            var stack = ChemicalRegistries.apparatusStack("test_dynamic_vessel", 750);
            check("generic stack carries the apparatus id",
                    "test_dynamic_vessel".equals(com.chemical.item.GenericApparatusItem.idOf(stack)));
            check("runtime apparatus declares a behavior component",
                    com.chemical.apparatus.ApparatusBehaviors.has(type, "reactable"));

            BlockPos pos = clearArea(4);
            level.setBlock(pos, ChemicalRegistries.GENERIC_APPARATUS_BLOCK.get().defaultBlockState(), 3);
            if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
            {
                check("generic block placed a vessel block entity", false);
                return;
            }
            be.loadFromItem(stack);
            check("placed generic block adopts the apparatus id",
                    "test_dynamic_vessel".equals(be.getApparatusId()));
            check("placed generic block adopts the capacity",
                    Math.abs(be.getContainer().getCapacity() - 750) < 1e-6);
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);

            // deleting the definition must not break a placed block (placeholder type)
            com.chemical.apparatus.ApparatusRegistry.remove("test_dynamic_vessel");
            VesselBlockEntity.tick(level, pos, level.getBlockState(pos), be);
            check("deleted apparatus keeps the placed block alive",
                    "test_dynamic_vessel".equals(be.getApparatusId()) && be.getVesselType() != null);
        }
        finally
        {
            com.chemical.apparatus.ApparatusRegistry.remove("test_dynamic_vessel");
            com.chemical.apparatus.ApparatusRegistry.reload();
        }
    }

    private static void portMating()""")
        p.write_text(t, encoding="utf-8")
        print("dynamic apparatus self-test added")

    # ---------------------------------------------------- models + lang
    p = ROOT / "art" / "gen_block_models.py"
    t = p.read_text(encoding="utf-8")
    if 'vessel_models("apparatus"' not in t:
        t = t.replace("""    formula_block()""", """    # generic runtime apparatus block: neutral beaker silhouette, size variants
    vessel_models("apparatus", "chemical:item/beaker", "beaker")
    formula_block()""")
        p.write_text(t, encoding="utf-8")
        print("generic apparatus block model generator added")

    p = ROOT / "art" / "data_gen.py"
    t = p.read_text(encoding="utf-8")
    t = t.replace('"chemical.machine.title": "Machine settings",',
                  '"chemical.machine.title": "Machine settings",\n           "block.chemical.apparatus": "Apparatus",\n           "item.chemical.apparatus": "Apparatus",')
    t = t.replace('"chemical.machine.title": "机器设置",',
                  '"chemical.machine.title": "机器设置",\n           "block.chemical.apparatus": "通用器材",\n           "item.chemical.apparatus": "通用器材",')
    p.write_text(t, encoding="utf-8")
    print("lang added for the generic apparatus")


if __name__ == "__main__":
    main()
