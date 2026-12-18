package com.chemical.apparatus.flowsheet;

import com.chemical.apparatus.network.NetworkNode;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import net.minecraft.core.Direction;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Pure helpers the flowsheet compiler uses for semantic ports and direction
 * validation. Kept separate from the compiler so the rules are unit-testable
 * without a world.
 */
public final class FlowsheetPortRules
{
    private FlowsheetPortRules()
    {
    }

    /** Semantic name when the node implements {@link FlowsheetPortNaming}, else the face name. */
    public static String portName(NetworkNode node, Direction face)
    {
        if (node instanceof FlowsheetPortNaming naming)
        {
            String name = naming.portName(face);
            if (name != null && !name.isBlank()) return name;
        }
        return face.name().toLowerCase(Locale.ROOT);
    }

    /** Declared direction when the node implements {@link FlowsheetPortNaming}, else null. */
    @Nullable
    public static PortDirection declaredDirection(NetworkNode node, Direction face)
    {
        return node instanceof FlowsheetPortNaming naming ? naming.declaredDirection(face) : null;
    }

    /**
     * Returns a human-readable violation when the declared direction of the
     * node's port conflicts with the edge direction, or null when it is fine.
     *
     * @param actual the direction the edge actually flows on this endpoint
     *               ({@code OUT} for the edge's from side, {@code IN} for the to side)
     */
    @Nullable
    public static String directionViolation(NetworkNode node, Direction face, PortDirection actual)
    {
        PortDirection declared = declaredDirection(node, face);
        if (declared == null || actual == null || declared == actual) return null;
        String kind = node.getNodeKind();
        String pos = node.getNodePos() == null ? "?" : node.getNodePos().toShortString();
        return "PORT_DIRECTION_MISMATCH: device " + kind + "@" + pos + " port '"
                + portName(node, face) + "' on " + face.name().toLowerCase(Locale.ROOT)
                + " declares " + declared + " but the edge flows " + actual
                + "; reverse the pump or move the connection to the other declared port";
    }
}
