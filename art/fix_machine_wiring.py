"""Fix: legacy machines get a BE, stirrer hotplate heats, cleaner use()."""

import pathlib
import re

ROOT = pathlib.Path(r"F:\mod\Chemical")
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # 1. remove the duplicated ensure block in both machine blocks
    for name in ("HeatingMantleBlock.java", "MagneticStirrerBlock.java"):
        p = SRC / "block" / name
        t = p.read_text(encoding="utf-8")
        t = t.replace('''        if (!level.isClientSide)
        {
            com.chemical.blockentity.MachineSettingsBlockEntity.ensure(level, pos);
        }
''', "")
        p.write_text(t, encoding="utf-8")
        print(name, "duplicate ensure removed")

    # 2. ensure() also syncs the new BE to clients
    p = SRC / "blockentity" / "MachineSettingsBlockEntity.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        BlockEntity created = new MachineSettingsBlockEntity(pos, state);
        level.setBlockEntity(created);
        return Optional.of((MachineSettingsBlockEntity) created);''','''        BlockEntity created = new MachineSettingsBlockEntity(pos, state);
        level.setBlockEntity(created);
        level.sendBlockUpdated(pos, state, state, 3);
        return Optional.of((MachineSettingsBlockEntity) created);''')
    p.write_text(t, encoding="utf-8")
    print("ensure syncs to clients")

    # 3. vessel: stirrer hotplate heats, legacy machines fall back to defaults
    p = SRC / "blockentity" / "VesselBlockEntity.java"
    t = p.read_text(encoding="utf-8")

    t = t.replace('''    /** Target temperature: machine setting below, alcohol lamp, or ambient. */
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
    }''','''    /** Target temperature: machine setting below, alcohol lamp, or ambient. */
    private double heatTarget()
    {
        if (isHeatedByMachine())
            return machineTarget();
        return hasHeatSource() ? HEATING_TEMPERATURE : ROOM_TEMPERATURE;
    }

    /** True when a heating mantle / stirring hotplate below is set to heat. */
    public boolean isHeatedByMachine()
    {
        if (level == null) return false;
        var belowState = level.getBlockState(worldPosition.below());
        boolean mantle = belowState.getBlock() instanceof com.chemical.block.HeatingMantleBlock;
        boolean stirrer = belowState.getBlock() instanceof com.chemical.block.MagneticStirrerBlock;
        if (!mantle && !stirrer) return false;
        // machines placed by older versions have no BE yet: legacy default heats
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition)
                .map(com.chemical.blockentity.MachineSettingsBlockEntity::isHeating)
                .orElse(true);
    }

    private double machineTarget()
    {
        var machine = level == null ? java.util.Optional.<com.chemical.blockentity.MachineSettingsBlockEntity>empty()
                : com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
        if (machine.isPresent()) return machine.get().getTargetTemperature();
        return level != null && level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock ? 120.0 : HEATING_TEMPERATURE;
    }''')

    t = t.replace('''        var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
        if (machine.isPresent() && machine.get().isHeating())
            return machine.get().getTargetTemperature();
    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */''','''    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */''')

    t = t.replace('''    public int getStirRpm()
    {
        if (level == null) return 0;
        var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
        if (machine.isEmpty()) return 0;
        if (!(level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock)) return 0;
        return machine.get().getRpm();
    }''','''    public int getStirRpm()
    {
        if (level == null) return 0;
        if (!(level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock)) return 0;
        // legacy machine without a BE keeps stirring at the old default speed
        return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition)
                .map(com.chemical.blockentity.MachineSettingsBlockEntity::getRpm)
                .orElse(300);
    }''')

    t = t.replace('''    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (level.getBlockState(worldPosition.below()).getBlock() instanceof com.chemical.block.HeatingMantleBlock)
        {
            var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(level, worldPosition);
            return machine.isEmpty() || machine.get().isHeating();
        }''','''    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (isHeatedByMachine()) return true;''')
    p.write_text(t, encoding="utf-8")
    print("vessel patched")

    # 4. reaction host HEATER covers the stirring hotplate too
    p = SRC / "reaction" / "VesselReactionHost.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''            if (below.getBlock() instanceof HeatingMantleBlock)
                return com.chemical.blockentity.MachineSettingsBlockEntity.below(level, getBlockPos())
                        .map(com.chemical.blockentity.MachineSettingsBlockEntity::isHeating).orElse(true);''',
                  '''            if (below.getBlock() instanceof HeatingMantleBlock
                    || below.getBlock() instanceof MagneticStirrerBlock)
                return vessel.isHeatedByMachine();''')
    p.write_text(t, encoding="utf-8")
    print("reaction host patched")


if __name__ == "__main__":
    main()
