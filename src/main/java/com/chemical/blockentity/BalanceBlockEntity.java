package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * P4.1 balance reading store. Right-clicking the balance with a filled chemical
 * container records the last measurement here: the mass rounded to 0.1 g
 * (stored as an integer number of 0.1 g so the saved value is exactly what the
 * player saw), the volume in millilitres, the substance count and the id of the
 * heaviest substance.
 *
 * <p>The reading is persisted ({@code saveAdditional}/{@code load}) and pushed
 * to nearby clients ({@code getUpdateTag}/{@code getUpdatePacket}) so the last
 * weighing survives a chunk unload and can be read back in world. The block
 * entity has no ticker: the reading only changes when the balance is used.</p>
 */
public class BalanceBlockEntity extends BlockEntity
{
    public static final String TAG_MASS_01G = "last_mass_01g";
    public static final String TAG_VOLUME_ML = "last_volume_ml";
    public static final String TAG_COUNT = "last_count";
    public static final String TAG_SUBSTANCE = "last_substance";

    /** Sentinel for "the balance has not weighed anything yet". */
    public static final int NO_READING = -1;
    /** Longer substance ids are data errors; truncate instead of growing NBT. */
    private static final int MAX_SUBSTANCE_CHARS = 64;

    private int lastMass01g = NO_READING;
    private double lastVolumeMl;
    private int lastCount;
    private String lastSubstance = "";

    public BalanceBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.BALANCE_BLOCK_ENTITY.get(), pos, state);
    }

    /** Weighs a container and stores the 0.1 g reading. */
    public void record(IChemicalContainer container)
    {
        if (container == null) return;
        record(container.getTotalMass(), container.getTotalVolume(),
                container.getContents().size(), heaviestSubstance(container));
    }

    /**
     * Stores one reading. Mass is rounded to 0.1 g with half-up rounding; a
     * negative or non-finite mass clears the reading (there is nothing to
     * weigh). Volume and count are clamped to non-negative values.
     */
    public void record(double massGrams, double volumeMl, int count, String substance)
    {
        lastMass01g = toMass01g(massGrams);
        lastVolumeMl = finiteNonNegative(volumeMl);
        lastCount = Math.max(0, count);
        lastSubstance = boundedSubstance(substance);
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public boolean hasReading()
    {
        return lastMass01g >= 0;
    }

    public int getLastMass01g()
    {
        return lastMass01g;
    }

    /** The stored reading as grams (0.1 g granularity). */
    public double getLastMassGrams()
    {
        return lastMass01g < 0 ? 0.0 : lastMass01g / 10.0;
    }

    public double getLastVolumeMl()
    {
        return lastVolumeMl;
    }

    public int getLastCount()
    {
        return lastCount;
    }

    public String getLastSubstance()
    {
        return lastSubstance;
    }

    /** Current reading as a value record (also the NBT round-trip shape). */
    public Reading reading()
    {
        return new Reading(lastMass01g, lastVolumeMl, lastCount, lastSubstance);
    }

    // --------------------------------------------------------------- helpers ----

    /** Milligrams cannot be weighed on a 0.1 g balance: round to 0.1 g, half up. */
    public static int toMass01g(double grams)
    {
        if (!Double.isFinite(grams) || grams < 0) return NO_READING;
        long tenths = Math.round(grams * 10.0);
        return (int) Math.max(NO_READING, Math.min(Integer.MAX_VALUE, tenths));
    }

    /** Id of the substance with the largest mass in the container, or "". */
    public static String heaviestSubstance(IChemicalContainer container)
    {
        if (container == null) return "";
        String best = "";
        double bestMass = 0;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            double mass = entry.getValue();
            if (mass > bestMass)
            {
                bestMass = mass;
                best = entry.getKey();
            }
        }
        return best == null ? "" : best;
    }

    private static double finiteNonNegative(double value)
    {
        return Double.isFinite(value) && value > 0 ? value : 0.0;
    }

    private static String boundedSubstance(String substance)
    {
        if (substance == null) return "";
        return substance.length() <= MAX_SUBSTANCE_CHARS
                ? substance : substance.substring(0, MAX_SUBSTANCE_CHARS);
    }

    /**
     * Immutable snapshot of one balance reading: {@code mass01g} is -1 when the
     * balance has never been used, otherwise the mass in tenths of a gram.
     */
    public record Reading(int mass01g, double volumeMl, int count, String substance)
    {
        public static final Reading NONE = new Reading(NO_READING, 0.0, 0, "");

        public boolean present()
        {
            return mass01g >= 0;
        }

        public double massGrams()
        {
            return mass01g < 0 ? 0.0 : mass01g / 10.0;
        }

        @Override
        public String toString()
        {
            return "Reading[" + mass01g + "x0.1g, " + volumeMl + "mL, " + count
                    + " substances, " + substance + "]";
        }
    }

    // ------------------------------------------------------------------- NBT ----

    /** Writes the P4.1 reading keys into {@code tag} (creating one when null). */
    public static CompoundTag writeReadings(@Nullable CompoundTag tag, Reading reading)
    {
        CompoundTag out = tag == null ? new CompoundTag() : tag;
        if (reading == null) reading = Reading.NONE;
        out.putInt(TAG_MASS_01G, Math.max(NO_READING, reading.mass01g()));
        out.putDouble(TAG_VOLUME_ML, finiteNonNegative(reading.volumeMl()));
        out.putInt(TAG_COUNT, Math.max(0, reading.count()));
        out.putString(TAG_SUBSTANCE, boundedSubstance(reading.substance()));
        return out;
    }

    /**
     * Reads a P4.1 reading, clamping malformed save data instead of throwing:
     * a missing key means no reading, a negative mass means no reading, and
     * NaN volume / negative count / over-long substance are normalised.
     */
    public static Reading readReadings(@Nullable CompoundTag tag)
    {
        if (tag == null || !tag.contains(TAG_MASS_01G)) return Reading.NONE;
        int mass01g = Math.max(NO_READING, tag.getInt(TAG_MASS_01G));
        return new Reading(mass01g, finiteNonNegative(tag.getDouble(TAG_VOLUME_ML)),
                Math.max(0, tag.getInt(TAG_COUNT)), boundedSubstance(tag.getString(TAG_SUBSTANCE)));
    }

    private void applyReadings(Reading reading)
    {
        lastMass01g = reading.mass01g();
        lastVolumeMl = reading.volumeMl();
        lastCount = reading.count();
        lastSubstance = reading.substance();
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        applyReadings(readReadings(tag));
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        writeReadings(tag, reading());
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        writeReadings(tag, reading());
        return tag;
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
