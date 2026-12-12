package com.chemical.apparatus.network;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.6 unit test of the alarm rule. The node state map is the only input of
 * {@link NetworkAlarm#isAlarm(ApparatusNetwork)}, so fake {@link NetworkNode}s
 * are enough: no level, block entity or registry is bootstrapped here.
 */
class NetworkAlarmTest
{
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    /** Minimal node whose only meaningful method is {@link #getNodeState()}. */
    private static NetworkNode node(BlockPos pos, Map<String, String> state)
    {
        return new NetworkNode()
        {
            @Override
            public BlockPos getNodePos()
            {
                return pos;
            }

            @Override
            public Level getNodeLevel()
            {
                return null;
            }

            @Override
            public String getNodeKind()
            {
                return "vessel";
            }

            @Override
            public List<NetworkPort> getPorts()
            {
                return List.of();
            }

            @Override
            public Map<String, String> getNodeState()
            {
                return state;
            }

            @Override
            public boolean isNetworkActive()
            {
                return false;
            }
        };
    }

    @SafeVarargs
    private static ApparatusNetwork network(Map<String, String>... nodeStates)
    {
        Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
        for (int i = 0; i < nodeStates.length; i++)
        {
            BlockPos pos = ORIGIN.offset(i, 0, 0);
            nodes.put(pos, node(pos, nodeStates[i]));
        }
        return new ApparatusNetwork(ORIGIN, nodes, Set.of());
    }

    @Test
    void everyFailureMarkerRaisesTheAlarm()
    {
        String[] codes = {
                "DEVICE_FAILED",
                "FLOW_THROTTLED",
                "INVALID_TOPOLOGY",
                "NO_CONVERGENCE"
        };
        for (String code : codes)
            assertTrue(NetworkAlarm.isAlarm(network(Map.of("status", code))),
                    "status " + code + " must raise the alarm");
    }

    @Test
    void failureMarkerIsMatchedInsideACompositeDiagnostic()
    {
        assertTrue(NetworkAlarm.isAlarm(network(Map.of(
                "error", "FLOW_THROTTLED: 200.0 -> 120.0 mL/s"))),
                "diagnostic text with a prefix must still match");
        assertTrue(NetworkAlarm.isAlarm(network(Map.of(
                "code", "STEP_FAILED(material_balance)"))),
                "suffixed diagnostic code must still match");
    }

    @Test
    void normalNodeStatesDoNotRaiseTheAlarm()
    {
        assertFalse(NetworkAlarm.isAlarm(network(Map.of())), "empty state");
        assertFalse(NetworkAlarm.isAlarm(network(Map.of(
                "apparatus", "flask",
                "temp", "25.0",
                "sealed", "true",
                "contents", "0",
                "attachments", "1",
                "seal", "OPEN"))), "normal vessel state");
        assertFalse(NetworkAlarm.isAlarm(network(Map.of(
                "status", "running",
                "contents", "2"))), "running device state");
        assertFalse(NetworkAlarm.isAlarm(network(Map.of(
                "coolant", "400 mL 20.0 C"))), "normal jacket state");
    }

    @Test
    void oneFailingNodeMakesTheWholeNetworkAlarm()
    {
        ApparatusNetwork network = network(
                Map.of("status", "running"),
                Map.of("apparatus", "beaker", "temp", "21.0"),
                Map.of("status", "DEVICE_FAILED"));
        assertTrue(NetworkAlarm.isAlarm(network));
    }

    @Test
    void markerOnlyCountsInAValueNotInAKey()
    {
        assertFalse(NetworkAlarm.isAlarm(network(Map.of("INVALID_TOPOLOGY", "running"))),
                "keys are not node status values");
    }

    @Test
    void nullNetworkAndNullValuesAreSafe()
    {
        assertFalse(NetworkAlarm.isAlarm(null));
        Map<String, String> withNull = new HashMap<>();
        withNull.put("status", null);
        assertFalse(NetworkAlarm.isAlarm(network(withNull)));
        assertFalse(NetworkAlarm.isAlarm(network((Map<String, String>) null)));
    }
}
