package com.chemical.core.stream;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArrayMaterialStreamTest
{
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    private static final SpeciesId ACETONE = new SpeciesId("acetone");

    @Test
    void newStreamIsEmptyAndHasPhysicalDefaults()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        assertEquals(0.0, stream.totalMolarFlow());
        assertTrue(stream.components().isEmpty());
        assertEquals(ArrayMaterialStream.DEFAULT_TEMPERATURE_K, stream.temperatureK());
        assertEquals(ArrayMaterialStream.DEFAULT_PRESSURE_PA, stream.pressurePa());
        assertEquals(Phase.LIQUID, stream.phase());
        assertEquals(0.0, stream.molarFlow(WATER));
        assertEquals(0, stream.componentCount());
        assertThrows(IndexOutOfBoundsException.class, () -> stream.speciesAt(0));
        assertThrows(IndexOutOfBoundsException.class, () -> stream.speciesAt(-1));
    }

    @Test
    void flowMutationsAreValidatedAndTotalIsExact()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setMolarFlow(WATER, 2.0);
        stream.addMolarFlow(WATER, 0.5);
        stream.setMolarFlow(ETHANOL, 1.25);

        assertEquals(2.5, stream.molarFlow(WATER), 0.0);
        assertEquals(3.75, stream.totalMolarFlow(), 1e-15);
        assertEquals(List.of(WATER, ETHANOL), new ArrayList<>(stream.components()));

        stream.addMolarFlow(WATER, -1.0);
        assertEquals(1.5, stream.molarFlow(WATER), 0.0);

        assertThrows(IllegalArgumentException.class, () -> stream.setMolarFlow(WATER, -1.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setMolarFlow(WATER, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> stream.setMolarFlow(WATER, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> stream.addMolarFlow(WATER, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> stream.addMolarFlow(WATER, -100.0));
        assertThrows(IllegalArgumentException.class, () -> stream.addMolarFlow(ACETONE, -1.0));
        assertThrows(NullPointerException.class, () -> stream.setMolarFlow(null, 1.0));
        assertThrows(NullPointerException.class, () -> stream.molarFlow(null));
    }

    @Test
    void zeroFlowRemovesComponentButKeepsStableSlotOrder()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setMolarFlow(WATER, 1.0);
        stream.setMolarFlow(ETHANOL, 2.0);
        stream.setMolarFlow(WATER, 0.0);

        assertEquals(1, stream.components().size());
        assertEquals(ETHANOL, stream.components().iterator().next());
        assertEquals(List.of(WATER, ETHANOL), List.of(stream.speciesAt(0), stream.speciesAt(1)),
                "slots keep the first insertion order");
        assertEquals(2, stream.componentCount());

        stream.setMolarFlow(WATER, 0.5);
        assertEquals(List.of(WATER, ETHANOL), new ArrayList<>(stream.components()));
    }

    @Test
    void temperaturePressureAndPhaseAreValidated()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setTemperatureK(353.15);
        stream.setPressurePa(0.0);
        stream.setPhase(Phase.GAS);
        assertEquals(353.15, stream.temperatureK(), 0.0);
        assertEquals(0.0, stream.pressurePa(), 0.0);
        assertEquals(Phase.GAS, stream.phase());

        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(0.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(-10.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> stream.setPressurePa(-1.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setPressurePa(Double.NaN));
        assertThrows(NullPointerException.class, () -> stream.setPhase(null));
    }

    @Test
    void clearZeroesCompositionButKeepsTemperatureAndPressure()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setMolarFlow(WATER, 1.0);
        stream.setMolarFlow(ETHANOL, 2.0);
        stream.setTemperatureK(320.0);
        stream.setPressurePa(200_000.0);

        stream.clear();

        assertEquals(0.0, stream.totalMolarFlow(), 0.0);
        assertTrue(stream.components().isEmpty());
        assertEquals(320.0, stream.temperatureK(), 0.0);
        assertEquals(200_000.0, stream.pressurePa(), 0.0);
        assertEquals(0.0, stream.molarFlow(WATER), 0.0);
    }

    @Test
    void copyFromCopiesCompositionAndState()
    {
        ArrayMaterialStream source = new ArrayMaterialStream();
        source.setMolarFlow(WATER, 1.5);
        source.setMolarFlow(ETHANOL, 0.5);
        source.setTemperatureK(340.0);
        source.setPressurePa(150_000.0);
        source.setPhase(Phase.AQUEOUS);

        ArrayMaterialStream copy = new ArrayMaterialStream(source);

        assertEquals(2.0, copy.totalMolarFlow(), 1e-15);
        assertEquals(1.5, copy.molarFlow(WATER), 0.0);
        assertEquals(0.5, copy.molarFlow(ETHANOL), 0.0);
        assertEquals(340.0, copy.temperatureK(), 0.0);
        assertEquals(150_000.0, copy.pressurePa(), 0.0);
        assertEquals(Phase.AQUEOUS, copy.phase());

        assertThrows(NullPointerException.class, () -> new ArrayMaterialStream((ArrayMaterialStream) null));
        assertFalse(copy.components().isEmpty());
    }

    @Test
    void seededSpeciesHaveZeroFlowUntilWritten()
    {
        ArrayMaterialStream stream = new ArrayMaterialStream(List.of(WATER, ETHANOL));
        assertEquals(2, stream.componentCount());
        assertTrue(stream.components().isEmpty());
        assertEquals(0.0, stream.molarFlow(WATER), 0.0);

        stream.addMolarFlow(ACETONE, 1.0);
        assertEquals(3, stream.componentCount());
        assertEquals(List.of(ACETONE), new ArrayList<>(stream.components()));
    }
}
