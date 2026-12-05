package com.chemical.telemetry;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Resolves a {@link TrendSource} adapter for a block position. Vessel and
 * continuous-process devices are adapted without touching their classes, so
 * their metric surface stays exactly the one the phase-3 kernel defines; the
 * process controller implements {@link TrendSource} itself (it owns a recorder).
 */
public final class TrendSources
{
    /** Channel ids of the vessel adapter. */
    public static final String[] VESSEL_CHANNELS =
            {"temperature", "pressure_kpa", "mass_g", "volume_ml"};
    /** Channel ids of the continuous device adapter. */
    public static final String[] CONTINUOUS_CHANNELS =
            {"temperature", "level_pct", "pressure_kpa"};

    private TrendSources()
    {
    }

    /**
     * Adapter for {@code pos}, or {@code null} when the block is not a
     * trend-capable device.
     */
    public static TrendSource resolve(Level level, BlockPos pos)
    {
        if (level == null || pos == null) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof com.chemical.blockentity.ControllerBlockEntity controller)
            return controller;
        if (be instanceof VesselBlockEntity vessel)
            return new VesselSource(vessel);
        if (be instanceof ContinuousProcessBlockEntity process)
            return new ContinuousSource(process);
        return null;
    }

    /** Vessel: temperature, compressor pressure, total mass and total volume. */
    public static final class VesselSource implements TrendSource
    {
        private final VesselBlockEntity vessel;

        public VesselSource(VesselBlockEntity vessel)
        {
            this.vessel = vessel;
        }

        @Override
        public String sourceId()
        {
            return "vessel";
        }

        @Override
        public int channelCount()
        {
            return VESSEL_CHANNELS.length;
        }

        @Override
        public String channelKey(int channel)
        {
            return VESSEL_CHANNELS[channel];
        }

        @Override
        public String channelLabelKey(int channel)
        {
            return switch (channel)
            {
                case 0 -> "chemical.trend.temperature";
                case 1 -> "chemical.trend.pressure";
                case 2 -> "chemical.trend.mass";
                default -> "chemical.trend.volume";
            };
        }

        @Override
        public boolean sample(double[] out)
        {
            if (vessel.isRemoved()) return false;
            IChemicalContainer container = vessel.getContainer();
            out[0] = container.getTemperature();
            out[1] = container.getPressureBoostKpa();
            double mass = 0.0;
            for (double grams : container.getContents().values()) mass += grams;
            out[2] = mass;
            out[3] = container.getTotalVolume();
            return true;
        }
    }

    /** Continuous process device: temperature, liquid level and pressure. */
    public static final class ContinuousSource implements TrendSource
    {
        private final ContinuousProcessBlockEntity process;

        public ContinuousSource(ContinuousProcessBlockEntity process)
        {
            this.process = process;
        }

        @Override
        public String sourceId()
        {
            return "continuous";
        }

        @Override
        public int channelCount()
        {
            return CONTINUOUS_CHANNELS.length;
        }

        @Override
        public String channelKey(int channel)
        {
            return CONTINUOUS_CHANNELS[channel];
        }

        @Override
        public String channelLabelKey(int channel)
        {
            return switch (channel)
            {
                case 0 -> "chemical.trend.temperature";
                case 1 -> "chemical.trend.level";
                default -> "chemical.trend.pressure";
            };
        }

        @Override
        public boolean sample(double[] out)
        {
            if (process.isRemoved()) return false;
            out[0] = process.getContainer().getTemperature();
            out[1] = process.liquidLevelPercent();
            out[2] = process.pressurePa() / 1000.0;
            return true;
        }
    }
}
