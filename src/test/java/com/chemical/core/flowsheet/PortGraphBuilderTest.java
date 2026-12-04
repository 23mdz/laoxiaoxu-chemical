package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.flowsheet.impl.PortGraphBuilder.BuildResult;
import com.chemical.core.flowsheet.impl.PortGraphBuilder.MultiplicityPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.chemical.core.flowsheet.TestDevices.device;
import static com.chemical.core.flowsheet.TestDevices.in;
import static com.chemical.core.flowsheet.TestDevices.out;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortGraphBuilderTest
{
    private static FlowDevice feed()
    {
        return device("feed", List.of(out("out")), context -> { });
    }

    private static FlowDevice sink()
    {
        return device("sink", List.of(in("in")), context -> { });
    }

    private static FlowDevice sink(String id)
    {
        return device(id, List.of(in("in")), context -> { });
    }

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
        {
            if (diagnostic.code().equals(code)) return true;
        }
        return false;
    }

    @Test
    void validGraphBuildsCompiledFlowsheet()
    {
        BuildResult result = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(sink())
                .connect("e1", "feed", "out", "sink", "in")
                .build();

        assertTrue(result.valid());
        assertTrue(result.diagnostics().isEmpty());
        CompiledFlowsheet flowsheet = result.requireFlowsheet();
        assertEquals(1, flowsheet.edges().size());
        assertEquals("e1", flowsheet.edges().iterator().next().edgeId());
        assertTrue(flowsheet.device("feed").isPresent());
        assertTrue(flowsheet.device("missing").isEmpty());
        assertTrue(flowsheet.edge("e1").isPresent());
        assertEquals(SolveStatus.PAUSED_UNLOADED, result.report().status());
        assertFalse(flowsheet.isDirty());
    }

    @Test
    void missingPortReturnsInvalidTopologyDiagnostic()
    {
        BuildResult result = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(sink())
                .connect("e1", "feed", "out", "sink", "missing")
                .build();

        assertFalse(result.valid());
        assertEquals(SolveStatus.INVALID_TOPOLOGY, result.report().status());
        assertTrue(hasCode(result.diagnostics(), "UNKNOWN_PORT"));
        assertTrue(hasCode(result.report().diagnostics(), "UNKNOWN_PORT"));
        assertThrows(IllegalStateException.class, result::requireFlowsheet);
    }

    @Test
    void portTypeMismatchIsInvalid()
    {
        FlowDevice gasSink = device("gas-sink", List.of(in("in", FlowsheetApi.PortType.GAS)), context -> { });
        BuildResult result = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(gasSink)
                .connect("e1", "feed", "out", "gas-sink", "in")
                .build();

        assertFalse(result.valid());
        assertTrue(hasCode(result.diagnostics(), "PORT_TYPE_MISMATCH"));
    }

    @Test
    void directionMismatchIsInvalid()
    {
        BuildResult result = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(sink())
                .connect("e1", "sink", "in", "feed", "out")
                .build();

        assertFalse(result.valid());
        assertTrue(hasCode(result.diagnostics(), "DIRECTION_MISMATCH"));
    }

    @Test
    void unknownDevicesAndDuplicateEdgesAreDiagnosed()
    {
        BuildResult unknown = new PortGraphBuilder()
                .addDevice(sink())
                .connect("e1", "ghost", "out", "sink", "in")
                .build();
        assertFalse(unknown.valid());
        assertTrue(hasCode(unknown.diagnostics(), "UNKNOWN_DEVICE"));

        BuildResult duplicate = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(sink())
                .connect("e1", "feed", "out", "sink", "in")
                .connect("e1", "feed", "out", "sink", "in")
                .build();
        assertFalse(duplicate.valid());
        assertTrue(hasCode(duplicate.diagnostics(), "DUPLICATE_EDGE"));
        assertTrue(hasCode(duplicate.diagnostics(), "DUPLICATE_CONNECTION"));
        assertTrue(hasCode(duplicate.diagnostics(), "PORT_ALREADY_CONNECTED"));
    }

    @Test
    void duplicateDeviceIdsAndPortNamesAreDiagnosed()
    {
        BuildResult duplicateDevice = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(feed())
                .build();
        assertFalse(duplicateDevice.valid());
        assertTrue(hasCode(duplicateDevice.diagnostics(), "DUPLICATE_DEVICE"));

        FlowDevice duplicatePorts = device("bad", List.of(in("in"), in("in")), context -> { });
        BuildResult duplicatePort = new PortGraphBuilder().addDevice(duplicatePorts).build();
        assertFalse(duplicatePort.valid());
        assertTrue(hasCode(duplicatePort.diagnostics(), "DUPLICATE_PORT"));
    }

    @Test
    void selfLoopRequiresExplicitOptIn()
    {
        FlowDevice circulation = device("circulation", List.of(in("in"), out("out")), context -> { });
        PortGraphBuilder builder = new PortGraphBuilder()
                .addDevice(circulation)
                .connect("loop", "circulation", "out", "circulation", "in");

        BuildResult rejected = builder.build();
        assertFalse(rejected.valid());
        assertTrue(hasCode(rejected.diagnostics(), "SELF_LOOP"));

        BuildResult accepted = new PortGraphBuilder()
                .addDevice(circulation)
                .allowSelfLoop(true)
                .connect("loop", "circulation", "out", "circulation", "in")
                .build();
        assertTrue(accepted.valid());
    }

    @Test
    void multiplicityPolicyControlsManifoldPorts()
    {
        FlowDevice mixer = device("mixer", List.of(in("a"), in("b"), out("out")), context -> { });
        FlowDevice secondFeed = device("feed2", List.of(out("out")), context -> { });

        PortGraphBuilder strict = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(secondFeed)
                .addDevice(mixer)
                .connect("e1", "feed", "out", "mixer", "a")
                .connect("e2", "feed2", "out", "mixer", "a");
        BuildResult rejected = strict.build();
        assertFalse(rejected.valid());
        assertTrue(hasCode(rejected.diagnostics(), "PORT_ALREADY_CONNECTED"));

        BuildResult inManifold = new PortGraphBuilder()
                .addDevice(feed())
                .addDevice(secondFeed)
                .addDevice(mixer)
                .multiplicityPolicy(MultiplicityPolicy.ALLOW_IN_MANIFOLD)
                .connect("e1", "feed", "out", "mixer", "a")
                .connect("e2", "feed2", "out", "mixer", "a")
                .build();
        assertTrue(inManifold.valid());

        FlowDevice splitter = device("splitter", List.of(in("in"), out("a"), out("b")), context -> { });
        BuildResult outManifold = new PortGraphBuilder()
                .addDevice(splitter)
                .addDevice(sink("sink1"))
                .addDevice(sink("sink2"))
                .multiplicityPolicy(MultiplicityPolicy.ALLOW_MULTI_MANIFOLD)
                .connect("e1", "splitter", "a", "sink1", "in")
                .connect("e2", "splitter", "a", "sink2", "in")
                .build();
        assertTrue(outManifold.valid());

        BuildResult outStrict = new PortGraphBuilder()
                .addDevice(splitter)
                .addDevice(sink("sink1"))
                .addDevice(sink("sink2"))
                .multiplicityPolicy(MultiplicityPolicy.ALLOW_IN_MANIFOLD)
                .connect("e1", "splitter", "a", "sink1", "in")
                .connect("e2", "splitter", "a", "sink2", "in")
                .build();
        assertFalse(outStrict.valid());
        assertTrue(hasCode(outStrict.diagnostics(), "PORT_ALREADY_CONNECTED"));
    }

    @Test
    void staticValidationMatchesBuilderValidation()
    {
        FlowDevice feed = feed();
        FlowDevice sink = sink();
        CompiledFlowsheet valid = new CompiledFlowsheet(List.of(feed, sink),
                List.of(new FlowsheetApi.PortEdge("e1", "feed", "out", "sink", "in")));
        assertTrue(PortGraphBuilder.validate(valid, MultiplicityPolicy.SINGLE_PORT_CONNECTION).isEmpty());

        FlowDevice gasSink = device("gas-sink", List.of(in("in", FlowsheetApi.PortType.GAS)), context -> { });
        CompiledFlowsheet wrong = new CompiledFlowsheet(List.of(feed, gasSink),
                List.of(new FlowsheetApi.PortEdge("e1", "feed", "out", "gas-sink", "in")));
        assertTrue(hasCode(PortGraphBuilder.validate(wrong, MultiplicityPolicy.SINGLE_PORT_CONNECTION),
                "PORT_TYPE_MISMATCH"));
    }

    @Test
    void emptyGraphIsValid()
    {
        BuildResult result = new PortGraphBuilder().build();
        assertTrue(result.valid());
        assertTrue(result.requireFlowsheet().devices().isEmpty());
        assertTrue(result.requireFlowsheet().edges().isEmpty());
    }
}
