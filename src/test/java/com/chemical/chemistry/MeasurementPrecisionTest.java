package com.chemical.chemistry;

import com.chemical.blockentity.BalanceBlockEntity;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.1/P4.2 metrology: the three volumetric reading tiers and the balance's
 * 0.1 g reading. The pure helpers below are the exact functions the pour path
 * ({@code VesselInteractions.pourMillilitres}) and the balance block entity
 * call, so this covers the tier error budgets, the 0.1 g rounding rule and the
 * block entity NBT round trip headlessly.
 */
class MeasurementPrecisionTest
{
    private static final double EPS = 1e-9;

    @Test
    void eachTierHasItsOwnToleranceAndGraduation()
    {
        assertEquals(5.0, MeasurementPrecision.CYLINDER.toleranceMl(), EPS);
        assertEquals(0.1, MeasurementPrecision.PIPETTE.toleranceMl(), EPS);
        assertEquals(0.02, MeasurementPrecision.BURETTE.toleranceMl(), EPS);
        assertTrue(MeasurementPrecision.CYLINDER.toleranceMl()
                > MeasurementPrecision.PIPETTE.toleranceMl());
        assertTrue(MeasurementPrecision.PIPETTE.toleranceMl()
                > MeasurementPrecision.BURETTE.toleranceMl());
    }

    @Test
    void quantizedVolumeStaysInsideEachTierErrorBudget()
    {
        double[] samples = {0.005, 0.03, 0.1, 0.37, 1.234, 2.5, 4.99, 5.0, 7.5,
                12.34, 25.0, 99.9, 250.0, 500.0};
        for (MeasurementPrecision tier : MeasurementPrecision.values())
        {
            for (double millilitres : samples)
            {
                double quantized = tier.quantize(millilitres);
                assertTrue(quantized > 0,
                        tier + " must keep a positive request positive: " + millilitres);
                assertTrue(Math.abs(quantized - millilitres) <= tier.toleranceMl() + EPS,
                        tier + " error " + (quantized - millilitres) + " mL for "
                                + millilitres + " mL exceeds its " + tier.toleranceMl() + " mL budget");
                double graduations = quantized / tier.graduationMl();
                assertEquals(Math.round(graduations), graduations, 1e-6,
                        tier + " must round onto its graduation grid: " + quantized + " mL");
            }
        }
    }

    @Test
    void theThreeTiersAreDistinguishable()
    {
        double requested = 0.034;
        double coarse = MeasurementPrecision.CYLINDER.quantize(requested);
        double fine = MeasurementPrecision.PIPETTE.quantize(requested);
        double micro = MeasurementPrecision.BURETTE.quantize(requested);
        assertEquals(5.0, coarse, EPS);
        assertEquals(0.1, fine, EPS);
        assertEquals(0.04, micro, EPS);
        assertTrue(coarse != fine && fine != micro,
                "the three tiers must read differently: " + coarse + " / " + fine + " / " + micro);
        assertEquals(coarse, MeasurementPrecision.CYLINDER.quantize(4.9), EPS);
        assertEquals(0.02, MeasurementPrecision.BURETTE.quantize(0.021), EPS);
    }

    @Test
    void zeroAndInvalidVolumesQuantizeToNothing()
    {
        for (MeasurementPrecision tier : MeasurementPrecision.values())
        {
            assertEquals(0.0, tier.quantize(0.0), 0.0);
            assertEquals(0.0, tier.quantize(-3.0), 0.0);
            assertEquals(0.0, tier.quantize(Double.NaN), 0.0);
            assertEquals(0.0, tier.quantize(Double.POSITIVE_INFINITY), 0.0);
        }
    }

    @Test
    void theHeldApparatusSelectsItsTier()
    {
        assertEquals(MeasurementPrecision.CYLINDER,
                MeasurementPrecision.forApparatus("measuring_cylinder"));
        assertEquals(MeasurementPrecision.CYLINDER,
                MeasurementPrecision.forApparatus("measuring_cup"));
        assertEquals(MeasurementPrecision.CYLINDER,
                MeasurementPrecision.forApparatus("graduated_tube"));
        assertEquals(MeasurementPrecision.PIPETTE,
                MeasurementPrecision.forApparatus("pipette"));
        assertEquals(MeasurementPrecision.PIPETTE,
                MeasurementPrecision.forApparatus("graduated_pipette"));
        assertEquals(MeasurementPrecision.PIPETTE,
                MeasurementPrecision.forApparatus("one_mark_pipette"));
        assertEquals(MeasurementPrecision.BURETTE,
                MeasurementPrecision.forApparatus("burette"));
        assertEquals(MeasurementPrecision.BURETTE,
                MeasurementPrecision.forApparatus("acid_burette"));
        assertEquals(MeasurementPrecision.BURETTE,
                MeasurementPrecision.forApparatus("semimicro_burette"));
        // plain glassware keeps the exact requested volume
        assertEquals(null, MeasurementPrecision.forApparatus("beaker"));
        assertEquals(null, MeasurementPrecision.forApparatus("reagent_bottle"));
        assertEquals(null, MeasurementPrecision.forApparatus(""));
        assertEquals(null, MeasurementPrecision.forApparatus(null));
    }

    @Test
    void massRoundsToTenthsOfAGram()
    {
        assertEquals(1100, BalanceBlockEntity.toMass01g(110.04));
        assertEquals(1101, BalanceBlockEntity.toMass01g(110.06));
        assertEquals(0, BalanceBlockEntity.toMass01g(0.0));
        assertEquals(1, BalanceBlockEntity.toMass01g(0.06));
        assertEquals(0, BalanceBlockEntity.toMass01g(0.04));
        assertEquals(123, BalanceBlockEntity.toMass01g(12.34));
        assertEquals(BalanceBlockEntity.NO_READING, BalanceBlockEntity.toMass01g(-1.0));
        assertEquals(BalanceBlockEntity.NO_READING, BalanceBlockEntity.toMass01g(Double.NaN));

        BalanceBlockEntity.Reading reading = new BalanceBlockEntity.Reading(1100, 100.0, 2, "water");
        assertTrue(reading.present());
        assertEquals(110.0, reading.massGrams(), EPS);
        assertFalse(BalanceBlockEntity.Reading.NONE.present());
        assertEquals(0.0, BalanceBlockEntity.Reading.NONE.massGrams(), 0.0);
    }

    @Test
    void balanceReadingRoundTripsThroughItsNbtTag()
    {
        BalanceBlockEntity.Reading original =
                new BalanceBlockEntity.Reading(1105, 104.5, 3, "water");
        CompoundTag tag = BalanceBlockEntity.writeReadings(null, original);
        assertEquals(1105, tag.getInt("last_mass_01g"));
        assertEquals(104.5, tag.getDouble("last_volume_ml"), EPS);
        assertEquals(3, tag.getInt("last_count"));
        assertEquals("water", tag.getString("last_substance"));
        assertEquals(original, BalanceBlockEntity.readReadings(tag));

        // an existing tag is reused, not replaced
        CompoundTag reused = new CompoundTag();
        assertSame(reused, BalanceBlockEntity.writeReadings(reused, original));

        // no reading yet
        assertEquals(BalanceBlockEntity.Reading.NONE, BalanceBlockEntity.readReadings(null));
        assertEquals(BalanceBlockEntity.Reading.NONE,
                BalanceBlockEntity.readReadings(new CompoundTag()));

        // malformed save values are normalised instead of throwing
        CompoundTag bad = new CompoundTag();
        bad.putInt("last_mass_01g", -9);
        bad.putDouble("last_volume_ml", Double.NaN);
        bad.putInt("last_count", -4);
        bad.putString("last_substance", "x".repeat(100));
        BalanceBlockEntity.Reading normalised = BalanceBlockEntity.readReadings(bad);
        assertFalse(normalised.present());
        assertEquals(0.0, normalised.volumeMl(), 0.0);
        assertEquals(0, normalised.count());
        assertEquals(64, normalised.substance().length());

        // writing clamps too, so the save never grows malformed values
        CompoundTag written = BalanceBlockEntity.writeReadings(new CompoundTag(),
                new BalanceBlockEntity.Reading(1100, Double.NaN, -2, null));
        assertEquals(0.0, written.getDouble("last_volume_ml"), 0.0);
        assertEquals(0, written.getInt("last_count"));
        assertEquals("", written.getString("last_substance"));
    }
}
