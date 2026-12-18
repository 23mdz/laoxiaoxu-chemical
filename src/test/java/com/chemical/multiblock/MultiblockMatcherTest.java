package com.chemical.multiblock;

import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockMatch;
import com.chemical.core.multiblock.MultiblockMatcher;
import com.chemical.core.multiblock.MultiblockPattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a structure detection: rotation, cell errors, ports and chunk safety. */
class MultiblockMatcherTest
{
    private static final LocalPos ORIGIN = new LocalPos(10, 64, -5);

    private static MultiblockMatch match(MultiblockPattern pattern, Dir facing,
                                         MultiblockTestSupport.FakeView view)
    {
        return MultiblockMatcher.match(pattern, ORIGIN, facing, view);
    }

    private static LocalPos world(LocalPos local, Dir facing)
    {
        return ORIGIN.offset(MultiblockPattern.rotateLocalToWorld(local, facing));
    }

    @Test
    void smallStructureMatchesInAllFourFacings()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        for (Dir facing : new Dir[]{Dir.NORTH, Dir.EAST, Dir.SOUTH, Dir.WEST})
        {
            MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
            MultiblockMatch match = match(pattern, facing, view);
            assertTrue(match.matched(), facing + ": " + match.diagnostics());
            assertEquals(27, match.checkedCells());
            assertEquals(1, match.interiorCount());
            assertEquals(0, match.mismatches());
            assertTrue(match.diagnostics().isEmpty());
        }
    }

    @Test
    void missingBlockIsReportedWithWorldPosition()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        LocalPos broken = world(new LocalPos(0, 1, -1), facing);
        view.put(broken, "minecraft:air");
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        assertEquals(1, match.mismatches());
        MultiblockDiagnostic diagnostic = match.diagnostics().get(0);
        assertEquals("MISSING_BLOCK", diagnostic.code());
        assertEquals(broken, diagnostic.world());
        assertTrue(diagnostic.message().contains("minecraft:iron_block"), diagnostic.message());
    }

    @Test
    void wrongBlockIsReported()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.NORTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.put(world(new LocalPos(1, 2, -1), facing), "minecraft:dirt");
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        assertTrue(match.diagnostics().stream().anyMatch(diagnostic -> "WRONG_BLOCK".equals(diagnostic.code())),
                match.diagnostics().toString());
        assertTrue(match.diagnostics().stream().anyMatch(diagnostic -> diagnostic.message().contains("minecraft:dirt")));
    }

    @Test
    void blockInAnAirOrInteriorCellIsUnexpected()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.EAST;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.put(world(new LocalPos(0, 1, 0), facing), "minecraft:iron_block");
        view.put(world(new LocalPos(1, 0, 1), facing), "minecraft:stone");
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        long unexpected = match.diagnostics().stream()
                .filter(diagnostic -> "UNEXPECTED_BLOCK".equals(diagnostic.code())).count();
        assertEquals(2, unexpected, match.diagnostics().toString());
    }

    @Test
    void optionalCellAcceptsAirOrAnAllowedBlockOnly()
    {
        MultiblockPattern pattern = MultiblockTestSupport.optional();
        Dir facing = Dir.SOUTH;
        LocalPos optionalCell = world(new LocalPos(-1, 0, 1), facing);
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        assertTrue(match(pattern, facing, view).matched(), "iron in optional cell");
        view.put(optionalCell, "minecraft:air");
        assertTrue(match(pattern, facing, view).matched(), "air in optional cell");
        view.put(optionalCell, "minecraft:dirt");
        MultiblockMatch wrong = match(pattern, facing, view);
        assertFalse(wrong.matched());
        assertTrue(wrong.diagnostics().stream().anyMatch(d -> "WRONG_BLOCK".equals(d.code())), wrong.diagnostics().toString());
    }

    @Test
    void portMustBeClearOrAttachedToATubeParticipant()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        LocalPos front = ORIGIN.relative(Dir.SOUTH);
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.put(front, "minecraft:stone");
        MultiblockMatch blocked = match(pattern, facing, view);
        assertFalse(blocked.matched());
        assertTrue(blocked.diagnostics().stream().anyMatch(d -> "PORT_BLOCKED".equals(d.code())), blocked.diagnostics().toString());
        view.put(front, "chemical:pipe");
        view.portPassable.add(front);
        assertTrue(match(pattern, facing, view).matched(), "a pipe on the port face is allowed");
    }

    @Test
    void shellBlockWithABlockEntityIsRejected()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        LocalPos shell = world(new LocalPos(-1, 0, -1), facing);
        view.blockEntities.add(shell);
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        assertEquals("SHELL_HAS_BLOCK_ENTITY", match.diagnostics().get(0).code());
    }

    @Test
    void unloadedMemberStopsBeforeReadingAnyBlock()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.unloaded.add(world(new LocalPos(-1, 1, -1), facing));
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        assertTrue(match.unloaded());
        assertEquals(0, match.checkedCells());
        assertEquals(0, view.reads, "the matcher must not read block states when a member is unloaded");
        assertEquals("MEMBERS_UNLOADED", match.diagnostics().get(0).code());
        assertTrue(match.diagnostics().get(0).message().contains("not loaded"));
    }

    @Test
    void unloadedPortNeighbourAlsoStopsTheCheck()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.unloaded.add(ORIGIN.relative(facing));
        MultiblockMatch match = match(pattern, facing, view);
        assertTrue(match.unloaded());
        assertEquals(0, view.reads);
        assertEquals("MEMBERS_UNLOADED", match.primaryCode());
    }

    @Test
    void controllerCellMustHoldTheControllerBlockEntity()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, facing);
        view.put(ORIGIN, "minecraft:iron_block");
        MultiblockMatch wrongBlock = match(pattern, facing, view);
        assertFalse(wrongBlock.matched());
        assertEquals("WRONG_BLOCK", wrongBlock.diagnostics().get(0).code());
        view.put(ORIGIN, "chemical:multiblock_controller");
        view.controllers.remove(ORIGIN);
        MultiblockMatch wrongEntity = match(pattern, facing, view);
        assertFalse(wrongEntity.matched());
        assertTrue(wrongEntity.diagnostics().stream().anyMatch(d -> "WRONG_BLOCK".equals(d.code())));
    }

    @Test
    void manyMismatchesAreCappedAtThirtyTwo()
    {
        MultiblockPattern pattern = MultiblockTestSupport.many();
        Dir facing = Dir.SOUTH;
        MultiblockTestSupport.FakeView view = new MultiblockTestSupport.FakeView();
        view.put(ORIGIN, pattern.controller());
        view.controllers.add(ORIGIN);
        view.blockEntities.add(ORIGIN);
        MultiblockMatch match = match(pattern, facing, view);
        assertFalse(match.matched());
        assertEquals(63, match.checkedCells());
        assertEquals(MultiblockMatch.MAX_DIAGNOSTICS, match.diagnostics().size());
        assertTrue(match.mismatches() >= 62, "mismatches=" + match.mismatches());
        assertEquals("MISSING_BLOCK", match.primaryCode());
    }

    @Test
    void verticalFacingIsRejected()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, ORIGIN, Dir.SOUTH);
        MultiblockMatch match = MultiblockMatcher.match(pattern, ORIGIN, Dir.UP, view);
        assertFalse(match.matched());
        assertEquals("INVALID_FACING", match.diagnostics().get(0).code());
        assertEquals(0, match.checkedCells());
    }
}
