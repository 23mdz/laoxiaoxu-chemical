package com.chemical.blockentity;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.6b: pure contract of the placeable gas tank. The block entity itself needs
 * the Forge registry, so the capacity / pressure clamps, the gas in/out
 * transfer, the NBT codec and the data-file rating are all static methods of
 * {@link GasTankBlockEntity} and are pinned here without a level.
 *
 * <p>The full block lifecycle (place, right-click, break, replace) runs in the
 * headless {@code GasTankSelfTest} on a real server; this suite guarantees the
 * math cannot duplicate or lose gas before that path is reached.</p>
 */
class GasTankBlockEntityTest
{
    private static final String GAS_A = "v76b_test_gas_a";
    private static final String GAS_B = "v76b_test_gas_b";
    private static final String LIQUID = "v76b_test_liquid";

    private static final double EPS = 1e-9;
    private static final List<String> OWNED = new ArrayList<>();

    @BeforeAll
    static void registerFixtures()
    {
        substance(GAS_A, "Cl2", SubstanceState.GAS, 70.9);
        substance(GAS_B, "O2", SubstanceState.GAS, 32.0);
        substance(LIQUID, "H2O", SubstanceState.LIQUID, 18.02);
    }

    @AfterAll
    static void removeFixtures()
    {
        for (String id : OWNED) SubstanceManager.remove(id);
        OWNED.clear();
    }

    @BeforeEach
    @AfterEach
    void restoreBundledRating()
    {
        GasTankBlockEntity.reloadConfig();
    }

    private static void substance(String id, String formula, SubstanceState state, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, state, 0xFFFFFFFF,
                1.0, molarMass, -100.0, 0.0, Set.of()));
        OWNED.add(id);
    }

    private static SimpleChemicalContainer tank(int capacity)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(capacity);
        container.setSealed(true);
        container.setTemperature(GasTankBlockEntity.AMBIENT_TEMPERATURE_C);
        return container;
    }

    private static SimpleChemicalContainer bottle(int capacity)
    {
        return tank(capacity);
    }

    // ---------------------------------------------------------- clamping ----

    @Test
    void capacityIsClampedToTheDocumentedRange()
    {
        assertEquals(GasTankBlockEntity.MIN_CAPACITY_ML,
                GasTankBlockEntity.clampCapacityMl(0));
        assertEquals(GasTankBlockEntity.MIN_CAPACITY_ML,
                GasTankBlockEntity.clampCapacityMl(-5));
        assertEquals(GasTankBlockEntity.MAX_CAPACITY_ML,
                GasTankBlockEntity.clampCapacityMl(2_000_000));
        assertEquals(5000, GasTankBlockEntity.clampCapacityMl(5000));
    }

    @Test
    void ratedPressureIsClampedToTheDocumentedRange()
    {
        assertEquals(GasTankBlockEntity.MIN_MAX_PRESSURE_KPA,
                GasTankBlockEntity.clampMaxPressureKpa(0.0), EPS);
        assertEquals(GasTankBlockEntity.DEFAULT_MAX_PRESSURE_KPA,
                GasTankBlockEntity.clampMaxPressureKpa(Double.NaN), EPS,
                "a NaN rating must never poison the pressure clamp");
        assertEquals(GasTankBlockEntity.MAX_MAX_PRESSURE_KPA,
                GasTankBlockEntity.clampMaxPressureKpa(1.0e9), EPS);
        assertEquals(2000.0, GasTankBlockEntity.clampMaxPressureKpa(2000.0), EPS);
    }

    @Test
    void measuredPressureIsClampedIntoZeroToRating()
    {
        assertEquals(0.0, GasTankBlockEntity.clampPressureKpa(Double.NaN, 2000.0), EPS);
        assertEquals(0.0, GasTankBlockEntity.clampPressureKpa(-1.0, 2000.0), EPS);
        assertEquals(2000.0, GasTankBlockEntity.clampPressureKpa(2500.0, 2000.0), EPS);
        assertEquals(101.0, GasTankBlockEntity.clampPressureKpa(101.0, 2000.0), EPS);
    }

    @Test
    void pressureIsTheSealedIdealGasPressureClampedToTheRating()
    {
        SimpleChemicalContainer tank = tank(5000);
        assertEquals(0.0, GasTankBlockEntity.pressureKpa(tank, 2000.0), EPS,
                "an empty tank reads 0 kPa");

        tank.insert(GAS_B, 5.0);
        double pressure = GasTankBlockEntity.pressureKpa(tank, 2000.0);
        assertTrue(pressure > 0.0 && pressure < 2000.0, "got " + pressure);

        tank.setPressureBoostKpa(5000.0);
        assertEquals(2000.0, GasTankBlockEntity.pressureKpa(tank, 2000.0), EPS,
                "a boost above the rating is clamped");

        tank.setSealed(false);
        assertEquals(0.0, GasTankBlockEntity.pressureKpa(tank, 2000.0), EPS,
                "an unsealed tank cannot hold pressure");
    }

    // -------------------------------------------------------- data table ----

    @Test
    void bundledRatingIsFiveLitresAtTwoMegapascal()
    {
        assertEquals(5000, GasTankBlockEntity.configCapacityMl());
        assertEquals(2000.0, GasTankBlockEntity.configMaxPressureKpa(), EPS);
    }

    @Test
    void dataFileRatingIsAppliedAndClamped()
    {
        assertTrue(GasTankBlockEntity.applyConfigJson(
                "{\"capacity_ml\": 8000, \"max_pressure_kpa\": 1500.0}", "test"));
        assertEquals(8000, GasTankBlockEntity.configCapacityMl());
        assertEquals(1500.0, GasTankBlockEntity.configMaxPressureKpa(), EPS);

        assertTrue(GasTankBlockEntity.applyConfigJson(
                "{\"capacity_ml\": -3, \"max_pressure_kpa\": 1.0e9}", "test"));
        assertEquals(GasTankBlockEntity.MIN_CAPACITY_ML, GasTankBlockEntity.configCapacityMl());
        assertEquals(GasTankBlockEntity.MAX_MAX_PRESSURE_KPA,
                GasTankBlockEntity.configMaxPressureKpa(), EPS);
    }

    @Test
    void corruptOrEmptyDataFileIsRejectedAndTheRatingIsKept()
    {
        assertTrue(GasTankBlockEntity.applyConfigJson(
                "{\"capacity_ml\": 7500, \"max_pressure_kpa\": 1200.0}", "test"));
        assertFalse(GasTankBlockEntity.applyConfigJson("{ not json", "test"));
        assertFalse(GasTankBlockEntity.applyConfigJson("[]", "test"));
        assertFalse(GasTankBlockEntity.applyConfigJson("{\"comment\": 1}", "test"));
        assertEquals(7500, GasTankBlockEntity.configCapacityMl());
        assertEquals(1200.0, GasTankBlockEntity.configMaxPressureKpa(), EPS);
    }

    // ------------------------------------------------------- gas in/out ----

    @Test
    void gasClassificationSeparatesGasFromLiquid()
    {
        SimpleChemicalContainer container = tank(5000);
        assertFalse(GasTankBlockEntity.hasGas(container));
        assertFalse(GasTankBlockEntity.hasNonGas(container));

        container.insert(GAS_A, 1.0);
        assertTrue(GasTankBlockEntity.hasGas(container));
        assertFalse(GasTankBlockEntity.hasNonGas(container));

        container.insert(LIQUID, 1.0);
        assertTrue(GasTankBlockEntity.hasGas(container));
        assertTrue(GasTankBlockEntity.hasNonGas(container));
        assertTrue(GasTankBlockEntity.isGas(GAS_A));
        assertFalse(GasTankBlockEntity.isGas(LIQUID));
        assertFalse(GasTankBlockEntity.isGas("v76b_not_registered"));
    }

    @Test
    void fillConservesMass()
    {
        SimpleChemicalContainer tank = tank(5000);
        SimpleChemicalContainer source = bottle(50_000);
        source.insert(GAS_A, 50.0);

        double moved = GasTankBlockEntity.fill(tank, source, 2000.0);

        assertTrue(moved > 0.0, "gas must flow into an empty tank");
        assertEquals(moved, tank.getMass(GAS_A), 1e-9);
        assertEquals(50.0, tank.getMass(GAS_A) + source.getMass(GAS_A), 1e-6,
                "no gas may be created or lost");
    }

    @Test
    void fillMovesGasOnlyAndLeavesTheLiquidBehind()
    {
        SimpleChemicalContainer tank = tank(5000);
        SimpleChemicalContainer source = bottle(5000);
        source.insert(GAS_A, 10.0);
        source.insert(LIQUID, 5.0);

        GasTankBlockEntity.fill(tank, source, 2000.0);

        assertTrue(tank.getMass(GAS_A) > 0.0);
        assertEquals(0.0, tank.getMass(LIQUID), EPS, "liquids are not tank gas");
        assertEquals(5.0, source.getMass(LIQUID), 1e-9, "the liquid stays in the source");
    }

    @Test
    void fillStopsAtCapacityAndReturnsTheLeftover()
    {
        SimpleChemicalContainer tank = tank(100);
        SimpleChemicalContainer source = bottle(1_000_000);
        source.insert(GAS_A, 1000.0);

        double moved = GasTankBlockEntity.fill(tank, source, 2000.0);

        assertTrue(moved > 0.0 && moved < 1000.0, "got " + moved);
        assertEquals(tank.getCapacity(), tank.getTotalVolume(), 1e-6,
                "the tank that is filled to capacity must be exactly full");
        assertEquals(1000.0, tank.getMass(GAS_A) + source.getMass(GAS_A), 1e-6,
                "the rejected excess gas returns to the source");
        assertTrue(GasTankBlockEntity.pressureKpa(tank, 2000.0) <= 2000.0);
    }

    @Test
    void aFullTankRejectsTheFill()
    {
        SimpleChemicalContainer tank = tank(500);
        tank.insert(GAS_A, 500.0 / 345.0634);
        assertTrue(GasTankBlockEntity.isFull(tank));

        SimpleChemicalContainer source = bottle(50_000);
        source.insert(GAS_A, 20.0);
        assertEquals(0.0, GasTankBlockEntity.fill(tank, source, 2000.0), EPS);
        assertEquals(20.0, source.getMass(GAS_A), 1e-9);
    }

    @Test
    void overpressureTankRejectsTheFill()
    {
        SimpleChemicalContainer tank = tank(5000);
        tank.setPressureBoostKpa(3000.0);
        assertTrue(GasTankBlockEntity.atPressureLimit(tank, 2000.0));

        SimpleChemicalContainer source = bottle(50_000);
        source.insert(GAS_A, 20.0);
        assertEquals(0.0, GasTankBlockEntity.fill(tank, source, 2000.0), EPS,
                "no gas may be forced into a tank already at its rating");
        assertEquals(20.0, source.getMass(GAS_A), 1e-9);
    }

    @Test
    void dischargeConservesMass()
    {
        SimpleChemicalContainer tank = tank(5000);
        tank.insert(GAS_B, 5.0);
        SimpleChemicalContainer target = bottle(5000);

        double moved = GasTankBlockEntity.discharge(tank, target);

        assertEquals(5.0, moved, 1e-9);
        assertEquals(0.0, tank.getMass(GAS_B), EPS, "the tank is drained");
        assertEquals(5.0, target.getMass(GAS_B), 1e-9);
    }

    @Test
    void dischargeOfAnEmptyTankMovesNothing()
    {
        SimpleChemicalContainer tank = tank(5000);
        SimpleChemicalContainer target = bottle(5000);
        assertEquals(0.0, GasTankBlockEntity.discharge(tank, target), EPS);
        assertTrue(target.isEmpty());
    }

    @Test
    void dischargeRefusesAnUnsealedTarget()
    {
        SimpleChemicalContainer tank = tank(5000);
        tank.insert(GAS_B, 5.0);
        SimpleChemicalContainer target = bottle(5000);
        target.setSealed(false);

        assertEquals(0.0, GasTankBlockEntity.discharge(tank, target), EPS);
        assertEquals(5.0, tank.getMass(GAS_B), 1e-9, "the gas stays in the tank");
    }

    @Test
    void dischargeIntoAFullTargetMovesNothing()
    {
        SimpleChemicalContainer tank = tank(5000);
        tank.insert(GAS_B, 5.0);
        SimpleChemicalContainer target = bottle(5000);
        target.insert(GAS_B, 5000.0 / 764.53125);
        assertTrue(GasTankBlockEntity.isFull(target));

        assertEquals(0.0, GasTankBlockEntity.discharge(tank, target), EPS);
        assertEquals(5.0, tank.getMass(GAS_B), 1e-9);
    }

    @Test
    void fillCarriesTheAssayIntoTheTank()
    {
        SimpleChemicalContainer tank = tank(5000);
        SimpleChemicalContainer source = bottle(50_000);
        source.insert(GAS_A, 50.0);
        source.setPurity(GAS_A, 0.4);

        GasTankBlockEntity.fill(tank, source, 2000.0);

        assertEquals(0.4, tank.getPurity(GAS_A), 1e-9,
                "a diluted gas must not arrive as pure gas");
    }

    // ------------------------------------------------------------ NBT ----

    @Test
    void nbtRoundtripKeepsTheWholeTankState()
    {
        SimpleChemicalContainer original = tank(5000);
        original.insert(GAS_A, 12.5);
        original.setPurity(GAS_A, 0.75);
        original.setTemperature(35.0);
        original.setPressureBoostKpa(120.0);

        CompoundTag tag = GasTankBlockEntity.writeNbt(5000, 2000.0, original);
        GasTankBlockEntity.TankNbt decoded = GasTankBlockEntity.readNbt(tag, 1, 1.0);

        assertEquals(5000, decoded.capacityMl());
        assertEquals(2000.0, decoded.maxPressureKpa(), EPS);

        SimpleChemicalContainer restored = tank(1);
        restored.deserializeNBT(decoded.containerTag());
        assertEquals(5000, restored.getCapacity());
        assertEquals(12.5, restored.getMass(GAS_A), 1e-9);
        assertEquals(0.75, restored.getPurity(GAS_A), 1e-9);
        assertEquals(35.0, restored.getTemperature(), EPS);
        assertEquals(120.0, restored.getPressureBoostKpa(), EPS);
        assertTrue(restored.isSealed());
    }

    @Test
    void nbtMalformedCapacityIsClamped()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt(GasTankBlockEntity.TAG_CAPACITY_ML, -20);
        GasTankBlockEntity.TankNbt decoded = GasTankBlockEntity.readNbt(tag, 5000, 2000.0);
        assertEquals(GasTankBlockEntity.MIN_CAPACITY_ML, decoded.capacityMl());
        assertEquals(GasTankBlockEntity.MIN_CAPACITY_ML,
                decoded.containerTag().getInt("capacity"));
    }

    @Test
    void nbtMalformedPressureFallsBackToTheDefault()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble(GasTankBlockEntity.TAG_MAX_PRESSURE_KPA, Double.NaN);
        GasTankBlockEntity.TankNbt decoded = GasTankBlockEntity.readNbt(tag, 5000, 1234.0);
        assertEquals(GasTankBlockEntity.DEFAULT_MAX_PRESSURE_KPA, decoded.maxPressureKpa(), EPS);
    }

    @Test
    void nbtUsesTheNestedContainerCapacityWhenTheExplicitKeyIsMissing()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag contents = new CompoundTag();
        contents.putInt("capacity", 8000);
        tag.put(GasTankBlockEntity.TAG_CONTAINER, contents);

        GasTankBlockEntity.TankNbt decoded = GasTankBlockEntity.readNbt(tag, 5000, 2000.0);
        assertEquals(8000, decoded.capacityMl(), "NBT may override the placed capacity");
    }

    @Test
    void nbtEmptyTagFallsBackToTheSuppliedDefaults()
    {
        GasTankBlockEntity.TankNbt decoded = GasTankBlockEntity.readNbt(new CompoundTag(), 5000, 2000.0);
        assertEquals(5000, decoded.capacityMl());
        assertEquals(2000.0, decoded.maxPressureKpa(), EPS);
    }

    // ------------------------------------------------- misc contract ----

    @Test
    void portsAreGasInAndGasOut()
    {
        assertEquals(List.of(GasTankBlockEntity.PORT_GAS_IN, GasTankBlockEntity.PORT_GAS_OUT),
                GasTankBlockEntity.ports());
    }

    @Test
    void syncSignatureTracksContentsTemperatureAndRating()
    {
        SimpleChemicalContainer tank = tank(5000);
        int empty = GasTankBlockEntity.syncSignature(5000, 2000.0, tank);

        tank.insert(GAS_A, 1.0);
        int charged = GasTankBlockEntity.syncSignature(5000, 2000.0, tank);
        assertNotEquals(empty, charged, "a fill must invalidate the sync snapshot");

        tank.setTemperature(40.0);
        int hot = GasTankBlockEntity.syncSignature(5000, 2000.0, tank);
        assertNotEquals(charged, hot, "a temperature change must reach the client");

        assertEquals(hot, GasTankBlockEntity.syncSignature(5000, 2000.0, tank),
                "an unchanged tank keeps one stable signature");
        assertNotEquals(hot, GasTankBlockEntity.syncSignature(6000, 2000.0, tank));
        assertNotEquals(hot, GasTankBlockEntity.syncSignature(5000, 1500.0, tank));
    }

    @Test
    void comparatorSignalScalesWithTheFillFraction()
    {
        assertEquals(0, GasTankBlockEntity.fillSignalFor(0.0, 1000));
        assertEquals(8, GasTankBlockEntity.fillSignalFor(500.0, 1000),
                "half a tank reports half the redstone scale");
        assertEquals(15, GasTankBlockEntity.fillSignalFor(1000.0, 1000));
        assertEquals(15, GasTankBlockEntity.fillSignalFor(2000.0, 1000),
                "an overfilled readout is clamped to the top of the scale");
        assertEquals(0, GasTankBlockEntity.fillSignalFor(0.0, 1));
    }
}
