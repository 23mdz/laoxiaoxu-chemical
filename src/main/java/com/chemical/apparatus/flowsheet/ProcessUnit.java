package com.chemical.apparatus.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;

/**
 * The unit-operation behaviour attached to one world device by the flowsheet
 * compiler. A {@link WorldFlowDevice} without a unit keeps the generic
 * storage/pipe behaviour (absorb the inlet streams into the mol holdup and emit
 * the scheduled design flow); a device with a unit delegates the whole step to
 * the corresponding {@code core/unitop} device instead.
 *
 * <p>Contract: the unit reads the device's input streams, updates the device
 * holdup and/or writes the output streams, and never touches the world
 * container directly; {@link WorldFlowDevice#commit()} writes the difference
 * back, so a failed step cannot half-move material.</p>
 */
public interface ProcessUnit
{
    /** Evaluates one solve step (fixed step or numerical sub-step). */
    void evaluate(WorldFlowDevice device, DeviceContext context) throws DeviceException;

    /** Called after the holdup was written back to the world container. */
    default void commit(WorldFlowDevice device)
    {
    }

    /** Short status line for {@code /chemical flowsheet} and the debug view. */
    default String describe()
    {
        return "";
    }
}
