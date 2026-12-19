package com.chemical.core.thermo.impl;

/**
 * Isothermal flash requested at a state that is single phase. Tier-1 flash is
 * defined only for states with a genuine vapour/liquid split; returning a
 * fabricated split (for example x = y = z) would corrupt the material balance,
 * so the state is reported instead.
 */
public final class SinglePhaseFlashException extends ThermoException
{
    private static final long serialVersionUID = 1L;

    public enum State
    {
        SUBCOOLED_LIQUID,
        SUPERHEATED_VAPOUR
    }

    private final State state;

    public SinglePhaseFlashException(State state, String message)
    {
        super(message);
        if (state == null) throw new IllegalArgumentException("state is required");
        this.state = state;
    }

    public State state()
    {
        return state;
    }
}
