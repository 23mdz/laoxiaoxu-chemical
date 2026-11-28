package com.chemical.sim;

import java.util.Arrays;

/**
 * Continuous reactor state: species amounts in mol, temperature in K, volume in
 * L. The amount vector is exposed directly so the integrator can work in place
 * without allocating.
 */
public final class SimState
{
    private final double[] moles;
    private double temperatureK;
    private double volumeL;

    public SimState(int speciesCount, double volumeL)
    {
        if (speciesCount <= 0) throw new IllegalArgumentException("species count");
        if (volumeL <= 0) throw new IllegalArgumentException("volume must be > 0");
        this.moles = new double[speciesCount];
        this.volumeL = volumeL;
        this.temperatureK = 298.15;
    }

    public int size()
    {
        return moles.length;
    }

    /** Direct amount vector in mol; mutate through {@link #setMoles}. */
    public double[] molesArray()
    {
        return moles;
    }

    public double moles(int i)
    {
        return moles[i];
    }

    public void setMoles(int i, double value)
    {
        moles[i] = Math.max(0.0, value);
    }

    public void addMoles(int i, double delta)
    {
        moles[i] = Math.max(0.0, moles[i] + delta);
    }

    public double concentration(int i)
    {
        return moles[i] / volumeL;
    }

    public double temperatureK()
    {
        return temperatureK;
    }

    public void setTemperatureK(double value)
    {
        temperatureK = Math.max(0.0, value);
    }

    public double volumeL()
    {
        return volumeL;
    }

    public void setVolumeL(double value)
    {
        if (value <= 0) throw new IllegalArgumentException("volume must be > 0");
        volumeL = value;
    }

    public double totalMass(ReactionNetwork network)
    {
        double mass = 0;
        for (int i = 0; i < moles.length; i++) mass += moles[i] * network.molarMass(i);
        return mass;
    }

    public double heatCapacity(ReactionNetwork network)
    {
        double c = 0;
        for (int i = 0; i < moles.length; i++) c += moles[i] * network.molarHeatCapacity(i);
        return c;
    }

    public SimState copy()
    {
        SimState copy = new SimState(moles.length, volumeL);
        System.arraycopy(moles, 0, copy.moles, 0, moles.length);
        copy.temperatureK = temperatureK;
        return copy;
    }

    @Override
    public String toString()
    {
        return "SimState{moles=" + Arrays.toString(moles) + ", T=" + temperatureK + "K, V=" + volumeL + "L}";
    }
}
