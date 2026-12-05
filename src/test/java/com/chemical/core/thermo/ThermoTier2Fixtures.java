package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.BinaryPairData;
import com.chemical.core.thermo.impl.BinaryVleDataset;
import com.chemical.core.thermo.impl.NrtlDirection;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/** Shared builders for the tier-2 binary-activity tests (synthetic in-memory data). */
final class ThermoTier2Fixtures
{
    static final String PAIR_FORMULA = "tau_ij = a_ij + b_ij/T_K";
    static final String ALPHA_FORMULA = "alpha_ij = alpha_ji";
    static final double GAS_CONSTANT = 8.314462618;

    private ThermoTier2Fixtures()
    {
    }

    static BinaryPairData nrtlPair(SpeciesId first, SpeciesId second, double alpha,
                                   double minK, double maxK,
                                   double a12, double b12, double a21, double b21)
    {
        return new BinaryPairData(first, second, BinaryPairData.Model.NRTL, alpha, minK, maxK,
                direction(a12, b12), direction(a21, b21),
                new BinaryPairData.FitProvenance("unit-test", "synthetic test data", 0,
                        "constructed in the test", "exact", "exact", 1.0, false),
                "unit-test", "exact", 1.0, false);
    }

    static BinaryPairData idealPair(SpeciesId first, SpeciesId second, double minK, double maxK)
    {
        return new BinaryPairData(first, second, BinaryPairData.Model.IDEAL, 0.3, minK, maxK,
                direction(0.0, 0.0), direction(0.0, 0.0),
                new BinaryPairData.FitProvenance("ideal_baseline", "unit-test", 0,
                        "tau = 0", "exact", "exact", 1.0, true),
                "unit-test", "exact", 1.0, true);
    }

    static NrtlDirection direction(double a, double b)
    {
        return new NrtlDirection(a, b, "unit-test", "exact", 1.0);
    }

    static BinaryVleDataset dataset(BinaryPairData... pairs)
    {
        return new BinaryVleDataset(List.of(pairs), List.of());
    }

    /** Minimal valid pair JSON used to exercise the strict loader. */
    static JsonObject minimalPairJson(String first, String second)
    {
        return JsonParser.parseString("""
                {
                  "schema": 1,
                  "pair": ["%s", "%s"],
                  "model": "nrtl",
                  "formula": "tau_ij = a_ij + b_ij/T_K",
                  "alpha_formula": "alpha_ij = alpha_ji",
                  "alpha": 0.3,
                  "alpha_source": "unit-test",
                  "temperature_range_k": {"min": 300.0, "max": 400.0},
                  "units": {"a": "dimensionless", "b": "K", "alpha": "dimensionless", "temperature": "K"},
                  "directions": {
                    "%s->%s": {"a": 0.5, "b": 100.0, "source": "unit-test", "uncertainty": "exact", "confidence": 1.0},
                    "%s->%s": {"a": 0.2, "b": 50.0, "source": "unit-test", "uncertainty": "exact", "confidence": 1.0}
                  },
                  "fit": {"kind": "unit-test", "source": "unit-test", "point_count": 0,
                          "method": "unit-test", "residual": "exact", "uncertainty": "exact",
                          "confidence": 1.0, "estimate": false},
                  "source": "unit-test",
                  "uncertainty": "exact",
                  "confidence": 1.0,
                  "estimate": false,
                  "validation": {"independent": true, "source": "unit-test", "points": []}
                }
                """.formatted(first, second, first, second, second, first)).getAsJsonObject();
    }

    static List<BinaryPairData> listOf(BinaryPairData... pairs)
    {
        return new ArrayList<>(List.of(pairs));
    }
}
