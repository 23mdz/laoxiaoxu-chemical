package com.chemical.apparatus.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi;
import net.minecraft.core.Direction;

import javax.annotation.Nullable;

/**
 * Internal hook (not part of the V17 public API) for a device that names its
 * physical faces with semantic flow ports, e.g. a multiblock controller's
 * {@code feed} / {@code product}.
 *
 * <p>The flowsheet compiler asks a {@code NetworkNode} that implements this
 * interface for the port name, type and declared flow direction of a face. A
 * null answer falls back to the legacy face name ({@code north}, {@code up},
 * ...) and {@code LIQUID}. Devices that only use face names need not implement
 * it and are compiled exactly as before.</p>
 *
 * <p>The two port-type enums are different on purpose:
 * {@link com.chemical.apparatus.PortType} is the glass-joint standard of the
 * physical network, while {@link FlowsheetApi.PortType} is the material type of
 * a flowsheet port. V9-a still emits only {@code LIQUID} on the flowsheet side.</p>
 */
public interface FlowsheetPortNaming
{
    /** Semantic port name on a world-facing side, or null when the face has no port. */
    @Nullable
    String portName(Direction face);

    /** Flowsheet material type of a world-facing side, or null when the face has no port. */
    @Nullable
    FlowsheetApi.PortType portType(Direction face);

    /** Declared flow direction of a world-facing side, or null when the face has no port. */
    @Nullable
    FlowsheetApi.PortDirection declaredDirection(Direction face);
}
