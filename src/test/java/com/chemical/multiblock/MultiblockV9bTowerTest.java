package com.chemical.multiblock;

import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockMatch;
import com.chemical.core.multiblock.MultiblockMatcher;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import com.chemical.multiblock.MultiblockTestSupport.FakeView;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-b shipped distillation tower pattern, structure matching, diagnostics and ports. */
class MultiblockV9bTowerTest
{
    private static final LocalPos ORIGIN = new LocalPos(10, 64, 10);

    private static String towerJson() throws IOException
    {
        return Files.readString(MultiblockTestSupport.resource(
                "data/chemical/multiblocks/distillation_tower.json"));
    }

    private static String reactorJson() throws IOException
    {
        return MultiblockTestSupport.shippedPatternJson();
    }

    private static MultiblockPattern tower()
    {
        try
        {
            return MultiblockTestSupport.pattern(towerJson(), "chemical:distillation_tower");
        }
        catch (IOException exception)
        {
            throw new AssertionError(exception);
        }
    }

    private static LocalPos localToWorld(MultiblockPattern pattern, LocalPos local, Dir facing)
    {
        return ORIGIN.offset(MultiblockPattern.rotateLocalToWorld(local, facing));
    }

    @Test
    void shippedTowerParsesWithTheDesignedShapeAndCounts()
    {
        MultiblockPattern pattern = tower();
        assertEquals("chemical:distillation_tower", pattern.id());
        assertEquals("chemical:multiblock_controller", pattern.controller());
        assertEquals("distillation_column", pattern.baseKind());
        assertEquals(MultiblockPattern.Maturity.EXPERIMENTAL, pattern.maturity());
        assertEquals(-1, pattern.min().x());
        assertEquals(-3, pattern.min().z());
        assertEquals(1, pattern.max().x());
        assertEquals(6, pattern.max().y());
        assertEquals(0, pattern.max().z());
        assertEquals(84, pattern.cellCount(), "3 x 7 x 4");
        assertEquals(5, pattern.interiorCount(), "one interior cell per process layer y=1..5");
        assertEquals(7, pattern.shellLayerCount());
        assertEquals(83, pattern.shellCellCount(), "all non-controller cells (shell + air + interior)");
        int shell = 0;
        int air = 0;
        int interior = 0;
        int controller = 0;
        for (MultiblockPattern.Cell cell : pattern.cells().values())
        {
            switch (cell.kind())
            {
                case BLOCKS, OPTIONAL_BLOCKS -> shell++;
                case AIR -> air++;
                case INTERIOR -> interior++;
                case CONTROLLER -> controller++;
            }
        }
        assertEquals(58, shell, "9 floor + 9 roof + 32 column + 8 window layer");
        assertEquals(20, air, "two air beside the controller + 6 layers of 3 air");
        assertEquals(5, interior);
        assertEquals(1, controller);
        assertEquals(84, shell + air + interior + controller);
        assertEquals(MultiblockPattern.CellKind.CONTROLLER, pattern.cellAt(LocalPos.ZERO).kind());
        assertEquals(MultiblockPattern.CellKind.INTERIOR, pattern.cellAt(new LocalPos(0, 1, -2)).kind());
        assertEquals(MultiblockPattern.CellKind.BLOCKS, pattern.cellAt(new LocalPos(0, 3, -1)).kind(),
                "y=3 window cell");
        assertTrue(pattern.cellAt(new LocalPos(0, 3, -1)).blocks().contains("minecraft:glass"));
        assertTrue(MultiblockPatternJson.unknownBlocks(pattern, id -> true).isEmpty());
    }

    @Test
    void towerPortsAreSemanticAndFaceTheDesignedSides()
    {
        MultiblockPattern pattern = tower();
        assertEquals(3, pattern.ports().size());
        MultiblockPattern.Port feed = pattern.portNamed("feed");
        MultiblockPattern.Port distillate = pattern.portNamed("distillate");
        MultiblockPattern.Port bottoms = pattern.portNamed("bottoms");
        assertNotNull(feed);
        assertNotNull(distillate);
        assertNotNull(bottoms);
        assertEquals(MultiblockPattern.Face.FRONT, feed.face());
        assertEquals(PortDirection.IN, feed.direction());
        assertEquals(MultiblockPattern.Face.RIGHT, distillate.face());
        assertEquals(PortDirection.OUT, distillate.direction());
        assertEquals(MultiblockPattern.Face.LEFT, bottoms.face());
        assertEquals(PortDirection.OUT, bottoms.direction());
        // facing north: front = north, right = east, left = west
        assertEquals("feed", pattern.portNameOnWorldFace(Dir.NORTH, Dir.NORTH));
        assertEquals("distillate", pattern.portNameOnWorldFace(Dir.EAST, Dir.NORTH));
        assertEquals("bottoms", pattern.portNameOnWorldFace(Dir.WEST, Dir.NORTH));
        // a rotated tower keeps the semantic names on its rotated faces
        assertEquals("distillate", pattern.portNameOnWorldFace(Dir.SOUTH, Dir.EAST));
        assertEquals("bottoms", pattern.portNameOnWorldFace(Dir.NORTH, Dir.EAST));
    }

    @Test
    void towerMatchesForAllFourFacings()
    {
        MultiblockPattern pattern = tower();
        for (Dir facing : new Dir[]{Dir.NORTH, Dir.EAST, Dir.SOUTH, Dir.WEST})
        {
            FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
            MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, facing, view);
            assertTrue(match.matched(), facing + " " + match.diagnostics());
            assertEquals(84, match.checkedCells(), facing + " cells");
            assertEquals(5, match.interiorCount());
            assertEquals(0, match.mismatches());
            assertFalse(match.unloaded());
        }
    }

    @Test
    void towerAcceptsBothShellBlocksAndTheGlassWindow()
    {
        MultiblockPattern pattern = tower();
        FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        view.put(localToWorld(pattern, new LocalPos(-1, 1, -3), Dir.NORTH),
                "chemical:polymer_insulation_block");
        view.put(localToWorld(pattern, new LocalPos(0, 3, -1), Dir.NORTH), "minecraft:glass");
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, view);
        assertTrue(match.matched(), match.diagnostics().toString());
    }

    @Test
    void missingWallBlockIsReportedWithItsPosition()
    {
        MultiblockPattern pattern = tower();
        FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        LocalPos broken = localToWorld(pattern, new LocalPos(-1, 1, -3), Dir.NORTH);
        view.put(broken, "minecraft:air");
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, view);
        assertFalse(match.matched());
        assertEquals(1, match.mismatches());
        assertTrue(match.diagnostics().stream().anyMatch(d -> "MISSING_BLOCK".equals(d.code())
                && broken.equals(d.world())), match.diagnostics().toString());
        assertEquals(5, match.interiorCount());
    }

    @Test
    void wrongBlockAndBrokenWindowAreDiagnosed()
    {
        MultiblockPattern pattern = tower();
        FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        view.put(localToWorld(pattern, new LocalPos(1, 2, -3), Dir.NORTH), "minecraft:dirt");
        view.put(localToWorld(pattern, new LocalPos(0, 3, -1), Dir.NORTH), "minecraft:iron_block");
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, view);
        assertFalse(match.matched());
        assertEquals(2, match.mismatches());
        long wrong = match.diagnostics().stream().filter(d -> "WRONG_BLOCK".equals(d.code())).count();
        assertEquals(2, wrong, match.diagnostics().toString());
        // the glass window is exclusive: iron is not a window material
        assertTrue(match.diagnostics().stream().anyMatch(d -> "WRONG_BLOCK".equals(d.code())
                && d.message().contains("minecraft:glass")
                && d.world() != null && d.world().equals(localToWorld(pattern, new LocalPos(0, 3, -1), Dir.NORTH))),
                match.diagnostics().toString());
    }

    @Test
    void airLaneCellsRejectBlocksButInteriorCellsSayInterior()
    {
        MultiblockPattern pattern = tower();
        FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        LocalPos airCell = localToWorld(pattern, new LocalPos(1, 1, 0), Dir.NORTH);
        LocalPos interiorCell = localToWorld(pattern, new LocalPos(0, 2, -2), Dir.NORTH);
        view.put(airCell, "minecraft:stone");
        view.put(interiorCell, "minecraft:stone");
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, view);
        assertFalse(match.matched());
        assertEquals(2, match.mismatches());
        assertTrue(match.diagnostics().stream().anyMatch(d -> "UNEXPECTED_BLOCK".equals(d.code())
                && airCell.equals(d.world()) && !d.message().contains("(interior)")), match.diagnostics().toString());
        assertTrue(match.diagnostics().stream().anyMatch(d -> "UNEXPECTED_BLOCK".equals(d.code())
                && interiorCell.equals(d.world()) && d.message().contains("(interior)")),
                match.diagnostics().toString());
    }

    @Test
    void portFacesAcceptPipeParticipantsAndRejectOtherBlocks()
    {
        MultiblockPattern pattern = tower();
        // right (distillate) port: the adjacent controller-plane air cell may hold a pipe
        FakeView pipeView = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        LocalPos rightFace = ORIGIN.relative(Dir.EAST);
        pipeView.put(rightFace, "chemical:pipe");
        pipeView.portPassable.add(rightFace);
        MultiblockMatch pipeMatch = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, pipeView);
        assertTrue(pipeMatch.matched(), pipeMatch.diagnostics().toString());

        FakeView blockedView = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        LocalPos bottomsFace = ORIGIN.relative(Dir.WEST);
        blockedView.put(bottomsFace, "minecraft:stone");
        MultiblockMatch blockedMatch = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, blockedView);
        assertFalse(blockedMatch.matched());
        assertTrue(blockedMatch.diagnostics().stream().anyMatch(d -> "PORT_BLOCKED".equals(d.code())
                && bottomsFace.equals(d.world()) && d.message().contains("'bottoms'")),
                blockedMatch.diagnostics().toString());
    }

    @Test
    void unloadedMemberStopsTheTowerCheckWithoutReadingBlocks()
    {
        MultiblockPattern pattern = tower();
        FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.NORTH);
        view.unloaded.add(localToWorld(pattern, new LocalPos(0, 5, -2), Dir.NORTH));
        int readsBefore = view.reads;
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.NORTH, view);
        assertTrue(match.unloaded());
        assertFalse(match.matched());
        assertTrue(match.diagnostics().stream().anyMatch(d -> "MEMBERS_UNLOADED".equals(d.code())));
        assertEquals(readsBefore, view.reads, "no block state is read once a member is unloaded");
    }

    @Test
    void registryLoadsBothShippedDevicesAndKeepsTheTowerSelectable()
    {
        try
        {
            MultiblockPatternRegistry registry = new MultiblockPatternRegistry();
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("chemical:large_reactor", reactorJson());
            sources.put("chemical:distillation_tower", towerJson());
            MultiblockPatternRegistry.Snapshot snapshot = registry.apply(sources, id -> true);
            assertEquals(2, snapshot.patterns().size(), snapshot.diagnostics().toString());
            assertTrue(snapshot.errors().isEmpty(), snapshot.diagnostics().toString());
            MultiblockPattern tower = snapshot.patterns().get("chemical:distillation_tower");
            MultiblockPattern reactor = snapshot.patterns().get("chemical:large_reactor");
            assertNotNull(tower);
            assertNotNull(reactor);
            assertEquals(8500, tower.scaling().capacityFor(6000, tower.interiorCount()));
            assertEquals(22, tower.scaling().stageCountFor(10, tower.shellLayerCount()));
            assertEquals(17500, reactor.scaling().capacityFor(4000, reactor.interiorCount()));
            assertEquals("chemical:distillation_tower", snapshot.sorted().get(0).id());
            // both target the same controller, so the selection list has both
            assertEquals(2, snapshot.forController("chemical:multiblock_controller").size());
        }
        catch (IOException exception)
        {
            throw new AssertionError(exception);
        }
    }
}
