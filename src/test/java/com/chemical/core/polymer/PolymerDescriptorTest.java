package com.chemical.core.polymer;

import com.chemical.core.polymer.PolymerDescriptor.Basis;
import com.chemical.core.polymer.PolymerDescriptor.Mechanical;
import com.chemical.core.polymer.PolymerDescriptor.Recycling;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.7: arithmetic and validation of {@link PolymerDescriptor}. The arithmetic
 * is exact (Mn = DP * repeat mass, Mw = Mn * PDI); the estimate flags are
 * metadata and must never be silently dropped.
 */
class PolymerDescriptorTest
{
    private static final Mechanical MECHANICAL =
            new Mechanical(25.0, 500.0, 800.0, Basis.ESTIMATED);

    private static Set<ProcessingMethod> processing()
    {
        return EnumSet.of(ProcessingMethod.EXTRUSION, ProcessingMethod.INJECTION_MOLDING);
    }

    private static Recycling recycling()
    {
        return new Recycling(EnumSet.of(RecyclingRoute.MECHANICAL), "regrind");
    }

    private static PolymerDescriptor.Builder valid()
    {
        return PolymerDescriptor.builder("polyethylene")
                .category(PolymerCategory.THERMOPLASTIC)
                .monomer("ethene")
                .repeatUnit("C2H4", 28.054)
                .degreeOfPolymerization(1000.0)
                .polydispersity(2.0)
                .molecularWeightBasis(Basis.ESTIMATED)
                .crosslinkFraction(0.0)
                .glassTransitionCelsius(-120.0)
                .densityGPerCm3(0.94)
                .mechanical(MECHANICAL)
                .processing(processing())
                .recycling(recycling())
                .note("model estimate");
    }

    @Test
    void computesMnMwAndPdiFromDegreeOfPolymerization()
    {
        PolymerDescriptor descriptor = valid().build();
        assertEquals(1000.0 * 28.054, descriptor.numberAverageMolarMassGPerMol(), 1.0e-9);
        assertEquals(1000.0 * 28.054 * 2.0, descriptor.weightAverageMolarMassGPerMol(), 1.0e-9);
        assertEquals(2.0, descriptor.computedPolydispersityIndex(), 1.0e-12);
        assertEquals(descriptor.polydispersityIndex(), descriptor.computedPolydispersityIndex(),
                1.0e-12);
    }

    @Test
    void pdiMustBeAtLeastOne()
    {
        assertThrows(IllegalArgumentException.class, () -> valid().polydispersity(0.999).build());
        assertThrows(IllegalArgumentException.class, () -> valid().polydispersity(Double.NaN).build());
        assertEquals(1.0, valid().polydispersity(1.0).build().computedPolydispersityIndex(),
                1.0e-12);
    }

    @Test
    void degreeOfPolymerizationMustBePositive()
    {
        assertThrows(IllegalArgumentException.class,
                () -> valid().degreeOfPolymerization(0.0).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().degreeOfPolymerization(-10.0).build());
    }

    @Test
    void thermosetRequiresCrosslinks()
    {
        assertThrows(IllegalArgumentException.class,
                () -> valid().category(PolymerCategory.THERMOSET).crosslinkFraction(0.0).build());
        PolymerDescriptor thermoset = valid().category(PolymerCategory.THERMOSET)
                .crosslinkFraction(0.6).build();
        assertEquals(PolymerCategory.THERMOSET, thermoset.category());
        assertTrue(thermoset.isCrosslinked());
        assertEquals(0.6, thermoset.crosslinkFraction(), 1.0e-12);
    }

    @Test
    void crosslinkFractionStaysInZeroOne()
    {
        assertThrows(IllegalArgumentException.class,
                () -> valid().crosslinkFraction(-0.01).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().crosslinkFraction(1.01).build());
        assertEquals(1.0, valid().crosslinkFraction(1.0).build().crosslinkFraction(), 0.0);
    }

    @Test
    void physicalFieldsRejectImpossibleValues()
    {
        assertThrows(IllegalArgumentException.class, () -> valid().densityGPerCm3(0.0).build());
        assertThrows(IllegalArgumentException.class, () -> valid().densityGPerCm3(Double.POSITIVE_INFINITY).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().glassTransitionCelsius(-274.0).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().repeatUnit("C2H4", 0.0).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().mechanical(new Mechanical(-1.0, 1.0, 1.0, Basis.ESTIMATED)).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().mechanical(new Mechanical(1.0, 1.0, Double.NaN, Basis.ESTIMATED)).build());
    }

    @Test
    void estimatedMolecularWeightNeedsAProvenanceNote()
    {
        assertThrows(IllegalArgumentException.class, () -> valid().note("").build());
        PolymerDescriptor measured = valid()
                .molecularWeightBasis(Basis.MEASURED)
                .note("")
                .build();
        assertFalse(measured.molecularWeightsEstimated());
        PolymerDescriptor derived = valid()
                .molecularWeightBasis(Basis.DERIVED, Basis.DERIVED, Basis.MEASURED)
                .note("Mn derived from DP")
                .build();
        assertTrue(derived.molecularWeightsEstimated());
        assertEquals(Basis.DERIVED, derived.numberAverageBasis());
        assertEquals(Basis.MEASURED, derived.polydispersityBasis());
        assertTrue(derived.molecularWeightProvenance().contains("Mn=DERIVED"));
    }

    @Test
    void processingAndRecyclingAreMandatoryAndImmutable()
    {
        assertThrows(IllegalArgumentException.class,
                () -> valid().processing(Set.of()).build());
        assertThrows(IllegalArgumentException.class,
                () -> valid().recycling(new Recycling(Set.of(), "none")).build());

        PolymerDescriptor descriptor = valid().build();
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.processing().add(ProcessingMethod.EXTRUSION));
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.recycling().routes().add(RecyclingRoute.PYROLYSIS));
        assertTrue(descriptor.route(RecyclingRoute.MECHANICAL).isPresent());
        assertTrue(descriptor.route(RecyclingRoute.SOLVENT).isEmpty());
    }

    @Test
    void builderRoundTripKeepsEveryValue()
    {
        PolymerDescriptor original = valid().build();
        PolymerDescriptor copy = original.toBuilder().build();
        assertEquals(original.substanceId(), copy.substanceId());
        assertEquals(original.category(), copy.category());
        assertEquals(original.monomerId(), copy.monomerId());
        assertEquals(original.numberAverageMolarMassGPerMol(),
                copy.numberAverageMolarMassGPerMol(), 1.0e-12);
        assertEquals(original.processing(), copy.processing());
        assertEquals(original.note(), copy.note());
        assertEquals(original, copy);
        assertEquals(original.hashCode(), copy.hashCode());
    }

    @Test
    void categoryParsingIsStrict()
    {
        assertEquals(PolymerCategory.THERMOPLASTIC, PolymerCategory.parse("thermoplastic"));
        assertEquals(PolymerCategory.THERMOSET, PolymerCategory.parse("THERMOSET"));
        assertThrows(IllegalArgumentException.class, () -> PolymerCategory.parse("plastic"));
        assertThrows(IllegalArgumentException.class, () -> PolymerCategory.parse(""));
        assertThrows(IllegalArgumentException.class, () -> Basis.parse("guessed"));
        assertEquals(RecyclingRoute.SOLVENT, RecyclingRoute.parse("solvent"));
        assertEquals(ProcessingMethod.FIBER_SPINNING,
                ProcessingMethod.parse("fiber_spinning"));
    }
}
