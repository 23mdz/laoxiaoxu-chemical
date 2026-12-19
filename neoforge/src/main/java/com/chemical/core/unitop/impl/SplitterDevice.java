package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Flow splitter: one inlet is divided into N outlets by a fixed set of
 * fractions.
 *
 * <p>Fractions are configured at construction and may be overridden at runtime
 * with parameters {@code fraction_0}, {@code fraction_1}, ... (the "valve
 * position"). The fractions must sum to 1 within {@code 1e-9}; otherwise the
 * split would not conserve mass and the device fails with
 * {@link UnitOpDiagnostics#SPLIT_NOT_CONSERVED}. Temperature, pressure and
 * phase are copied unchanged to every outlet.</p>
 */
public final class SplitterDevice extends AbstractFlowDevice
{
    private static final double FRACTION_SUM_TOLERANCE = 1.0e-9;

    private final int outletCount;
    private final double[] defaultFractions;

    /** Two equal outlets. */
    public SplitterDevice(String id)
    {
        this(id, 2);
    }

    /** {@code outletCount} equal outlets. */
    public SplitterDevice(String id, int outletCount)
    {
        this(id, equalFractions(outletCount));
    }

    public SplitterDevice(String id, double... fractions)
    {
        super(id, buildPorts(fractions));
        if (fractions == null || fractions.length == 0)
            throw new IllegalArgumentException("a splitter needs at least one outlet");
        validateFractions(fractions, "constructor");
        this.outletCount = fractions.length;
        this.defaultFractions = fractions.clone();
    }

    private static double[] equalFractions(int outletCount)
    {
        if (outletCount < 1) throw new IllegalArgumentException("a splitter needs at least one outlet");
        double[] fractions = new double[outletCount];
        java.util.Arrays.fill(fractions, 1.0 / outletCount);
        return fractions;
    }

    private static List<PortSpec> buildPorts(double[] fractions)
    {
        int count = fractions == null ? 0 : fractions.length;
        List<PortSpec> ports = new ArrayList<>(count + 1);
        ports.add(inlet("in"));
        for (int index = 0; index < count; index++) ports.add(outlet(portName(index), PortType.LIQUID));
        return ports;
    }

    /** Outlet port name at {@code index}. */
    public static String portName(int index)
    {
        return "out" + index;
    }

    public int outletCount()
    {
        return outletCount;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream in = requireInput(context, "in");
        verifyStream(in, "splitter inlet");
        double[] fractions = resolveFractions(context);
        Map<SpeciesId, Double> inletFlows = flowsOf(in);

        for (int index = 0; index < outletCount; index++)
        {
            MutableMaterialStream out = output(context, portName(index));
            if (out == null) continue;
            LinkedHashMap<SpeciesId, Double> split = new LinkedHashMap<>();
            double fraction = fractions[index];
            if (fraction != 0.0)
            {
                for (Map.Entry<SpeciesId, Double> entry : inletFlows.entrySet())
                    split.put(entry.getKey(), entry.getValue() * fraction);
            }
            writeStream(out, split, in.temperatureK(), in.pressurePa(), in.phase());
        }
    }

    private double[] resolveFractions(DeviceContext context) throws DeviceException
    {
        double[] fractions = new double[outletCount];
        double sum = 0.0;
        for (int index = 0; index < outletCount; index++)
        {
            fractions[index] = parameter(context, "fraction_" + index, defaultFractions[index]);
            if (!(fractions[index] >= 0.0 && fractions[index] <= 1.0))
                throw failure(UnitOpDiagnostics.INVALID_SPLIT_FRACTION,
                        "splitter fraction_" + index + " must be within 0..1, got " + fractions[index]);
            sum += fractions[index];
        }
        if (Math.abs(sum - 1.0) > FRACTION_SUM_TOLERANCE)
            throw failure(UnitOpDiagnostics.SPLIT_NOT_CONSERVED,
                    "splitter fractions sum to " + sum + " instead of 1; mass would not be conserved");
        return fractions;
    }

    private static void validateFractions(double[] fractions, String where)
    {
        double sum = 0.0;
        for (int index = 0; index < fractions.length; index++)
        {
            double fraction = fractions[index];
            if (!Double.isFinite(fraction) || fraction < 0.0 || fraction > 1.0)
                throw new IllegalArgumentException(where + ": splitter fraction " + index
                        + " must be finite and within 0..1, got " + fraction);
            sum += fraction;
        }
        if (Math.abs(sum - 1.0) > FRACTION_SUM_TOLERANCE)
            throw new IllegalArgumentException(where + ": splitter fractions sum to " + sum
                    + " instead of 1; mass would not be conserved");
    }
}
