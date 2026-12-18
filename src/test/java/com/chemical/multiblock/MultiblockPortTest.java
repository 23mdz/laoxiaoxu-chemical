package com.chemical.multiblock;

import com.chemical.apparatus.flowsheet.FlowsheetPortNaming;
import com.chemical.apparatus.flowsheet.FlowsheetPortRules;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockPattern;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a semantic ports, four-way rotation and the flowsheet naming rules. */
class MultiblockPortTest
{
    private static final Dir[] HORIZONTAL_DIRS = {Dir.NORTH, Dir.EAST, Dir.SOUTH, Dir.WEST};

    @Test
    void localFrontAlwaysPointsAtTheControllerFacing()
    {
        for (Dir facing : HORIZONTAL_DIRS)
        {
            assertEquals(facing, MultiblockPattern.Face.FRONT.toWorld(facing));
            assertEquals(facing.opposite(), MultiblockPattern.Face.BACK.toWorld(facing));
            assertEquals(facing.counterClockWise(), MultiblockPattern.Face.LEFT.toWorld(facing));
            assertEquals(facing.clockWise(), MultiblockPattern.Face.RIGHT.toWorld(facing));
            LocalPos front = MultiblockPattern.rotateLocalToWorld(new LocalPos(0, 0, 1), facing);
            assertEquals(new LocalPos(facing.stepX(), 0, facing.stepZ()), front, "front " + facing);
            LocalPos left = MultiblockPattern.rotateLocalToWorld(new LocalPos(1, 0, 0), facing);
            Dir leftDir = facing.counterClockWise();
            assertEquals(new LocalPos(leftDir.stepX(), 0, leftDir.stepZ()), left, "left " + facing);
            LocalPos back = MultiblockPattern.rotateLocalToWorld(new LocalPos(0, 0, -1), facing);
            assertEquals(new LocalPos(-facing.stepX(), 0, -facing.stepZ()), back, "back " + facing);
        }
        assertEquals(Dir.UP, MultiblockPattern.Face.UP.toWorld(Dir.EAST));
        assertEquals(Dir.DOWN, MultiblockPattern.Face.DOWN.toWorld(Dir.WEST));
    }

    @Test
    void eastAndWestUseTheHandedRotationNotTheDocsSwappedFormula()
    {
        // +Z front -> EAST, +X left -> NORTH (facing east, north is on the left)
        assertEquals(new LocalPos(1, 0, 0), MultiblockPattern.rotateLocalToWorld(new LocalPos(0, 0, 1), Dir.EAST));
        assertEquals(new LocalPos(0, 0, -1), MultiblockPattern.rotateLocalToWorld(new LocalPos(1, 0, 0), Dir.EAST));
        // +Z front -> WEST, +X left -> SOUTH
        assertEquals(new LocalPos(-1, 0, 0), MultiblockPattern.rotateLocalToWorld(new LocalPos(0, 0, 1), Dir.WEST));
        assertEquals(new LocalPos(0, 0, 1), MultiblockPattern.rotateLocalToWorld(new LocalPos(1, 0, 0), Dir.WEST));
    }

    @Test
    void patternPortsResolveByWorldFaceForEveryFacing()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        for (Dir facing : HORIZONTAL_DIRS)
        {
            MultiblockPattern.Port feed = pattern.portOnWorldFace(facing, facing);
            MultiblockPattern.Port product = pattern.portOnWorldFace(facing.clockWise(), facing);
            assertNotNull(feed, "feed on " + facing);
            assertNotNull(product, "product on " + facing);
            assertEquals("feed", feed.name());
            assertEquals("product", product.name());
            assertEquals(PortDirection.IN, feed.direction());
            assertEquals(PortDirection.OUT, product.direction());
            assertEquals(PortType.LIQUID, feed.type());
            assertEquals(PortType.LIQUID, product.type());
            assertEquals("feed", pattern.portNameOnWorldFace(facing, facing));
            assertNull(pattern.portOnWorldFace(facing.opposite(), facing));
            assertNull(pattern.portOnWorldFace(Dir.UP, facing));
        }
    }

    @Test
    void semanticPortNamesAndDeclaredDirectionsAreUsedByTheRules()
    {
        FakeNode node = new FakeNode(new net.minecraft.core.BlockPos(1, 2, 3), true);
        assertEquals("feed", FlowsheetPortRules.portName(node, Direction.NORTH));
        assertEquals("south", FlowsheetPortRules.portName(node, Direction.SOUTH), "undeclared face falls back");
        assertEquals(PortDirection.IN, FlowsheetPortRules.declaredDirection(node, Direction.NORTH));
        assertNull(FlowsheetPortRules.declaredDirection(node, Direction.SOUTH));
        assertNull(FlowsheetPortRules.directionViolation(node, Direction.NORTH, PortDirection.IN));
        String violation = FlowsheetPortRules.directionViolation(node, Direction.NORTH, PortDirection.OUT);
        assertNotNull(violation);
        assertTrue(violation.contains("PORT_DIRECTION_MISMATCH"), violation);
        assertTrue(violation.contains("feed"), violation);
        assertTrue(violation.contains("declares IN"), violation);
    }

    @Test
    void plainNodesKeepLegacyFaceNamesAndAreNeverDirectionChecked()
    {
        PlainNode node = new PlainNode(new net.minecraft.core.BlockPos(4, 5, 6));
        assertEquals("north", FlowsheetPortRules.portName(node, Direction.NORTH));
        assertEquals("down", FlowsheetPortRules.portName(node, Direction.DOWN));
        assertNull(FlowsheetPortRules.declaredDirection(node, Direction.NORTH));
        assertNull(FlowsheetPortRules.directionViolation(node, Direction.NORTH, PortDirection.OUT));
        assertNull(FlowsheetPortRules.directionViolation(node, Direction.DOWN, PortDirection.IN));
    }

    @Test
    void directionMismatchNamesTheEndpointAndSemanticPort()
    {
        FakeNode node = new FakeNode(new net.minecraft.core.BlockPos(-2, 64, 7), true);
        String violation = FlowsheetPortRules.directionViolation(node, Direction.NORTH, PortDirection.OUT);
        assertNotNull(violation);
        assertTrue(violation.contains("multiblock@-2, 64, 7"), violation);
        assertTrue(violation.contains("north"), violation);
    }

    private static final class FakeNode implements NetworkNode, FlowsheetPortNaming
    {
        private final net.minecraft.core.BlockPos pos;
        private final boolean naming;

        FakeNode(net.minecraft.core.BlockPos pos, boolean naming)
        {
            this.pos = pos;
            this.naming = naming;
        }

        @Override
        public net.minecraft.core.BlockPos getNodePos()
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
            return "multiblock";
        }

        @Override
        public List<NetworkPort> getPorts()
        {
            return List.of();
        }

        @Override
        public Map<String, String> getNodeState()
        {
            return Map.of();
        }

        @Override
        public boolean isNetworkActive()
        {
            return false;
        }

        @Override
        @Nullable
        public String portName(Direction face)
        {
            return naming && face == Direction.NORTH ? "feed" : null;
        }

        @Override
        @Nullable
        public PortType portType(Direction face)
        {
            return naming && face == Direction.NORTH ? PortType.LIQUID : null;
        }

        @Override
        @Nullable
        public PortDirection declaredDirection(Direction face)
        {
            return naming && face == Direction.NORTH ? PortDirection.IN : null;
        }
    }

    private static final class PlainNode implements NetworkNode
    {
        private final net.minecraft.core.BlockPos pos;

        PlainNode(net.minecraft.core.BlockPos pos)
        {
            this.pos = pos;
        }

        @Override
        public net.minecraft.core.BlockPos getNodePos()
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
            return Map.of();
        }

        @Override
        public boolean isNetworkActive()
        {
            return false;
        }
    }
}
