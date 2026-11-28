"""Gas compressor: container pressure boost + block/BE/registration/model/data/lang/tests."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ------------------------------------------------- container boost
    p = SRC / "container" / "IChemicalContainer.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    default void setDissolved(String substanceId, boolean dissolved)
    {
    }
}''', '''    default void setDissolved(String substanceId, boolean dissolved)
    {
    }

    /** Extra pressure applied by a compressor (kPa), added only when sealed. */
    default double getPressureBoostKpa()
    {
        return 0.0;
    }

    default void setPressureBoostKpa(double boostKpa)
    {
    }
}''')
    p.write_text(t, encoding="utf-8")
    print("IChemicalContainer boost defaults added")

    p = SRC / "container" / "SimpleChemicalContainer.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("    private double temperature = 20.0;", "    private double temperature = 20.0;\n    private double pressureBoostKpa = 0.0;")
    t = t.replace('''    @Override
    public void setDissolved(String substanceId, boolean dissolved)''','''    @Override
    public double getPressureBoostKpa()
    {
        return pressureBoostKpa;
    }

    @Override
    public void setPressureBoostKpa(double boostKpa)
    {
        this.pressureBoostKpa = boostKpa;
    }

    @Override
    public void setDissolved(String substanceId, boolean dissolved)''')
    # NBT: find serializeNBT / read
    t = t.replace('''        tag.putDouble("temperature", temperature);''','''        tag.putDouble("temperature", temperature);
        tag.putDouble("pressureBoostKpa", pressureBoostKpa);''')
    t = t.replace('''        if (tag.contains("temperature")) temperature = tag.getDouble("temperature");''','''        if (tag.contains("temperature")) temperature = tag.getDouble("temperature");
        if (tag.contains("pressureBoostKpa")) pressureBoostKpa = tag.getDouble("pressureBoostKpa");''')
    p.write_text(t, encoding="utf-8")
    print("SimpleChemicalContainer boost + NBT added")

    # ------------------------------------------------- PressureModel includes boost
    p = SRC / "chemistry" / "PressureModel.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        double moles = gasMoles(container);
        // P(Pa) = n R T / V(m3); V(m3) = litres / 1000
        return moles * GAS_CONSTANT * kelvin / (volumeLitres / 1000.0) / 1000.0;''','''        double moles = gasMoles(container);
        // P(Pa) = n R T / V(m3); V(m3) = litres / 1000, plus any compressor boost
        return moles * GAS_CONSTANT * kelvin / (volumeLitres / 1000.0) / 1000.0
                + container.getPressureBoostKpa();''')
    p.write_text(t, encoding="utf-8")
    print("PressureModel adds compressor boost")

    # ------------------------------------------------- VesselBlockEntity reads compressor below
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        be.tickCounter++;
        be.updateTemperature();''','''        be.tickCounter++;
        be.updateTemperature();
        be.updatePressureBoost();''')
    t = t.replace('''    /** Drives the temperature towards the current heat target. */''','''    /** Applies the compressor below as a pressure boost (sealed vessels only). */
    private void updatePressureBoost()
    {
        double boost = 0.0;
        if (level != null && container.isSealed())
        {
            if (level.getBlockEntity(worldPosition.below()) instanceof com.chemical.blockentity.CompressorBlockEntity c
                    && c.isActive())
                boost = com.chemical.blockentity.CompressorBlockEntity.TARGET_PRESSURE_KPA;
        }
        if (Math.abs(container.getPressureBoostKpa() - boost) > 0.5)
        {
            container.setPressureBoostKpa(boost);
            markForSync();
        }
    }

    /** Drives the temperature towards the current heat target. */''')
    p.write_text(t, encoding="utf-8")
    print("VesselBlockEntity reads compressor below")

    # ------------------------------------------------- registries: field + branch
    p = SRC / "ChemicalRegistries.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    /** Pump block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.PumpBlockEntity>> PUMP_BLOCK_ENTITY;''','''    /** Pump block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.PumpBlockEntity>> PUMP_BLOCK_ENTITY;
    /** Compressor block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.CompressorBlockEntity>> COMPRESSOR_BLOCK_ENTITY;
    /** Compressor blocks. */
    public static final java.util.List<RegistryObject<Block>> COMPRESSOR_BLOCKS = new java.util.ArrayList<>();''')
    t = t.replace('''        else if (t.hasFlag("STIRRER"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }''','''        else if (t.hasFlag("STIRRER"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else if (t.hasFlag("COMPRESSOR"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.CompressorBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.METAL).noOcclusion()));
            COMPRESSOR_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }''')
    p.write_text(t, encoding="utf-8")
    print("registries compressor branch added")

    # ------------------------------------------------- ChemicalMod: BE type
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    ChemicalRegistries.PUMP_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pump",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.PumpBlockEntity::new,
                        ChemicalRegistries.PUMP_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));''','''    ChemicalRegistries.PUMP_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("pump",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.PumpBlockEntity::new,
                        ChemicalRegistries.PUMP_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));

        ChemicalRegistries.COMPRESSOR_BLOCK_ENTITY = ChemicalRegistries.BLOCK_ENTITIES.register("compressor",
                () -> BlockEntityType.Builder.of(com.chemical.blockentity.CompressorBlockEntity::new,
                        ChemicalRegistries.COMPRESSOR_BLOCKS.stream()
                                .map(RegistryObject::get).toArray(Block[]::new)).build(null));''')
    p.write_text(t, encoding="utf-8")
    print("ChemicalMod compressor BE type registered")

    # ------------------------------------------------- data_gen: apparatus entry + lang
    p = ROOT / "art" / "data_gen.py"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''("magnetic_stirrer", "Magnetic Stirring Hotplate", "磁搅拌电加热套", "stirrer", 500, [250, 500, 1000], ["STIRRER"], "#9aa3ad",''','''("magnetic_stirrer", "Magnetic Stirring Hotplate", "磁搅拌电加热套", "stirrer", 500, [250, 500, 1000], ["STIRRER"], "#9aa3ad",''')
    t = t.replace('''    MACHINE_FLAGS = ("PLACEABLE", "ATTACH", "MANTLE", "STIRRER", "PUMP", "PIPE")''','''    MACHINE_FLAGS = ("PLACEABLE", "ATTACH", "MANTLE", "STIRRER", "PUMP", "PIPE", "COMPRESSOR")''')
    # append compressor entry after stirrer entry (line with magnetic_stirrer tuple)
    t = t.replace('''("magnetic_stirrer", "Magnetic Stirring Hotplate", "磁搅拌电加热套", "stirrer", 500, [250, 500, 1000], ["STIRRER"], "#9aa3ad",
"electric magnetic stirring hotplate"),''','''("magnetic_stirrer", "Magnetic Stirring Hotplate", "磁搅拌电加热套", "stirrer", 500, [250, 500, 1000], ["STIRRER"], "#9aa3ad",
"electric magnetic stirring hotplate"),
("compressor", "Gas Compressor", "气体压缩机", "compressor", 0, [], ["COMPRESSOR"], "#b09a6a",
"brass laboratory gas compressor"),''')
    # lang keys
    t = t.replace('"chemical.msg.compressor_on": "Compressor: ON",',
                  '"chemical.msg.compressor_on": "Compressor: ON",\n           "chemical.msg.compressor_off": "Compressor: OFF",')
    t = t.replace('"chemical.msg.compressor_off": "压缩机：开",',
                  '"chemical.msg.compressor_off": "压缩机：关",\n           "chemical.msg.compressor_on": "压缩机：开",')
    p.write_text(t, encoding="utf-8")
    print("data_gen compressor entry + lang added")

    # ------------------------------------------------- gen_block_models: compressor branch + texture
    p = ROOT / "art" / "gen_block_models.py"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        elif "STIRRER" in flags:
            machine_block(aid, "chemical:block/magnetic_stirrer_top")
            n_machine += 1''','''        elif "STIRRER" in flags:
            machine_block(aid, "chemical:block/magnetic_stirrer_top")
            n_machine += 1
        elif "COMPRESSOR" in flags:
            machine_block(aid, "chemical:block/compressor_top")
            n_machine += 1''')
    t = t.replace('''    # machine settings screen (176 x 120): panel + slider wells''','''    # compressor top: brass plate with a pressure port
    comp = Image.new("RGBA", (16, 16), (176, 154, 106, 255))
    cd = ImageDraw.Draw(comp)
    cd.rectangle((2, 2, 13, 13), outline=(80, 64, 40, 255))
    cd.rectangle((5, 5, 10, 10), fill=(200, 178, 130, 255))
    cd.ellipse((6, 6, 9, 9), fill=(70, 55, 35, 255))
    save(comp, "compressor_top.png")

    # machine settings screen (176 x 120): panel + slider wells''')
    p.write_text(t, encoding="utf-8")
    print("gen_block_models compressor branch + texture added")


if __name__ == "__main__":
    main()
