"""1.3.0 release: machine settings screen, texture, lang, tests, docs."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ---------------------------------------------------------- GUI texture
    p = ROOT / "art" / "gen_block_models.py"
    t = p.read_text(encoding="utf-8")
    if "machine.png" not in t:
        t = t.replace('''    img.save(d / "formula.png")''','''    img.save(d / "formula.png")

    # machine settings screen (176 x 120): panel + slider wells
    machine = Image.new("RGBA", (176, 120), (30, 30, 38, 255))
    md = ImageDraw.Draw(machine)
    md.rectangle((0, 0, 175, 119), outline=(90, 90, 110, 255))
    md.rectangle((3, 3, 172, 116), outline=(50, 50, 62, 255))
    md.rectangle((7, 30, 169, 53), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    md.rectangle((7, 60, 169, 83), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    machine.save(d / "machine.png")''')
        p.write_text(t, encoding="utf-8")
        print("GUI texture generator patched")

    # ------------------------------------------------------------------ lang
    p = ROOT / "art" / "data_gen.py"
    t = p.read_text(encoding="utf-8")
    if "chemical.machine.title" not in t:
        t = t.replace('"chemical.tooltip.attachments": "Attachments: %s",',
                      '"chemical.tooltip.attachments": "Attachments: %s",\n'
                      '           "chemical.machine.title": "Machine Settings",\n'
                      '           "chemical.machine.temperature": "Temperature: %s C",\n'
                      '           "chemical.machine.rpm": "Stirring: %s RPM",')
        t = t.replace('"chemical.tooltip.attachments": "已安装器材：%s",',
                      '"chemical.tooltip.attachments": "已安装器材：%s",\n'
                      '           "chemical.machine.title": "设备设置",\n'
                      '           "chemical.machine.temperature": "目标温度：%s °C",\n'
                      '           "chemical.machine.rpm": "搅拌转速：%s RPM",')
        p.write_text(t, encoding="utf-8")
        print("lang keys patched")

    # ----------------------------------------------------------------- tests
    p = SRC / "debug" / "ChemistrySelfTest.java"
    t = p.read_text(encoding="utf-8")
    anchor = "    /** 分段蒸馏、回流冷凝、Claisen 缩合、成肽、酰基化、酯的酸水解 */"
    test = '''    /** 电加热套 / 磁搅拌电加热套的设置与钳位。 */
    private static void machineSettings()
    {
        var mantleItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("heating_mantle");
        var stirrerItem = com.chemical.ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("magnetic_stirrer");
        check("mantle and stirrer blocks are registered",
                mantleItem != null && mantleItem.isPresent() && stirrerItem != null && stirrerItem.isPresent());
        if (mantleItem == null || !mantleItem.isPresent() || stirrerItem == null || !stirrerItem.isPresent())
            return;

        var mantleBlock = ((net.minecraft.world.item.BlockItem) mantleItem.get()).getBlock();
        var stirrerBlock = ((net.minecraft.world.item.BlockItem) stirrerItem.get()).getBlock();
        var mantle = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, mantleBlock.defaultBlockState());
        var stirrer = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, stirrerBlock.defaultBlockState());

        check("mantle defaults to 250 C and no stirring (" + mantle.getTargetTemperature() + ")",
                Math.abs(mantle.getTargetTemperature() - 250.0) < 1e-6 && mantle.getRpm() == 0);
        check("stirring hotplate defaults to 120 C and 300 RPM ("
                        + stirrer.getTargetTemperature() + " C, " + stirrer.getRpm() + ")",
                Math.abs(stirrer.getTargetTemperature() - 120.0) < 1e-6 && stirrer.getRpm() == 300);

        mantle.setTargetTemperature(999);
        check("temperature clamps at 400 C", Math.abs(mantle.getTargetTemperature() - 400.0) < 1e-6);
        mantle.setTargetTemperature(-50);
        check("temperature clamps at 20 C", Math.abs(mantle.getTargetTemperature() - 20.0) < 1e-6);
        mantle.setTargetTemperature(20);
        check("20 C means not heating", !mantle.isHeating());
        mantle.setTargetTemperature(180);
        check("180 C means heating", mantle.isHeating());

        stirrer.setRpm(5000);
        check("RPM clamps at 1200", stirrer.getRpm() == 1200);
        stirrer.setRpm(-10);
        check("negative RPM clamps to 0", stirrer.getRpm() == 0 && !stirrer.isStirring());
        stirrer.setRpm(450);
        check("positive RPM means stirring", stirrer.isStirring());

        var tag = mantle.serializeNBT();
        var copy = new com.chemical.blockentity.MachineSettingsBlockEntity(
                net.minecraft.core.BlockPos.ZERO, mantleBlock.defaultBlockState());
        copy.load(tag);
        check("machine settings survive NBT roundtrip ("
                        + copy.getTargetTemperature() + " C)", Math.abs(copy.getTargetTemperature() - 180.0) < 1e-6);
    }

    /** 分段蒸馏、回流冷凝、Claisen 缩合、成肽、酰基化、酯的酸水解 */'''
    if "machineSettings" not in t:
        t = t.replace(anchor, test)
        t = t.replace("        placementPriority();", "        placementPriority();\n        machineSettings();")
        p.write_text(t, encoding="utf-8")
        print("machine settings tests added")

    # --------------------------------------------------------------- version
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.2.1", "mod_version=1.3.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.3.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    entry = """## 1.3.0 (settable machines)

- Heating mantle is now a block entity with a settings screen: target temperature 20-400 C (set 20 to switch it off), the vessel above converges to that temperature instead of a fixed 250 C
- Magnetic stirring hotplate has a settings screen with target temperature (20-400 C) AND stirring speed (0-1200 RPM); stirring reactions only match while RPM > 0, and the mounted stir rod turns at the configured speed
- Both machines open their screen on bare-hand right click, and yield to held block items so pipes/vessels can still be placed against them
- New MachineSettings menu/screen/packet and a generated GUI texture
- 161 checks + 27 walkthroughs

"""
    marker = "## 1.2.1 (connection & placement fix)"
    t = t.replace(marker, entry + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")


if __name__ == "__main__":
    main()
