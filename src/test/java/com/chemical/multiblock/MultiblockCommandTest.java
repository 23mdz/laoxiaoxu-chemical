package com.chemical.multiblock;

import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.command.ChemicalCommands;
import com.chemical.command.MultiblockCommands;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockMatcher;
import com.chemical.core.multiblock.MultiblockMatch;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import com.chemical.core.multiblock.MultiblockState;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a {@code /chemical multiblock ...}: Brigadier tree and pure output contract. */
class MultiblockCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void registerCommands()
    {
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterEach
    void resetPatterns()
    {
        MultiblockPatterns.apply(Map.of());
    }

    private static CommandSourceStack consoleSource(List<String> messages)
    {
        CommandSource source = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                messages.add(component.getString());
            }

            @Override
            public boolean acceptsSuccess()
            {
                return true;
            }

            @Override
            public boolean acceptsFailure()
            {
                return true;
            }

            @Override
            public boolean shouldInformAdmins()
            {
                return false;
            }
        };
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null,
                2, "console", Component.literal("console"), null, null);
    }

    private static int execute(String command, List<String> messages)
    {
        try
        {
            return dispatcher.execute(command, consoleSource(messages));
        }
        catch (Exception exception)
        {
            throw new AssertionError("command failed: /" + command, exception);
        }
    }

    @Test
    void multiblockSubtreeIsMountedUnderChemical()
    {
        var root = dispatcher.getRoot().getChild("chemical");
        assertNotNull(root, "the chemical root must stay registered");
        var multiblock = root.getChild("multiblock");
        assertNotNull(multiblock, "V9-a multiblock subtree");
        for (String name : List.of("list", "status", "pos", "inspect", "validate", "assemble", "disassemble"))
            assertNotNull(multiblock.getChild(name), "multiblock " + name);
        assertNotNull(multiblock.getChild("status").getChild("pos"));
        assertNotNull(multiblock.getChild("inspect").getChild("pos"));
        assertNotNull(multiblock.getChild("validate").getChild("pos"));
        assertNotNull(multiblock.getChild("assemble").getChild("pos"));
        assertNotNull(multiblock.getChild("assemble").getChild("pos").getChild("pattern"));
        assertNotNull(multiblock.getChild("disassemble").getChild("pos"));
        assertNotNull(multiblock.getChild("pos").getChild("pos"));
    }

    @Test
    void listCommandReportsTheAppliedPattern()
    {
        MultiblockPatterns.apply(Map.of(
                ResourceLocation.tryParse("test:small"), MultiblockTestSupport.SMALL_JSON));
        List<String> messages = new ArrayList<>();
        assertEquals(1, execute("chemical multiblock list", messages));
        String all = String.join("\n", messages);
        assertTrue(all.contains("revision 1"), all);
        assertTrue(all.contains("test:small"), all);
        assertTrue(all.contains("EXPERIMENTAL"), all);
        assertTrue(all.contains("feed(IN,front)"), all);
    }

    @Test
    void statusWithoutAPlayerFailsGracefully()
    {
        List<String> messages = new ArrayList<>();
        assertEquals(0, execute("chemical multiblock status", messages));
        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("player is required"), messages.get(0));
    }

    @Test
    void formatListShowsPatternPortsScalingAndLoadReport()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        MultiblockPatternRegistry.Snapshot snapshot = new MultiblockPatternRegistry.Snapshot(
                Map.of(pattern.id(), pattern),
                List.of(MultiblockDiagnostic.warning("UNKNOWN_BLOCK", "block x is not registered")), 5);
        List<String> lines = MultiblockCommands.formatList(snapshot);
        String all = String.join("\n", lines);
        assertNotNull(lines);
        assertTrue(lines.get(0).contains("revision 5"), lines.get(0));
        assertTrue(all.contains("test:small"), all);
        assertTrue(all.contains("base_kind=cstr_reactor"), all);
        assertTrue(all.contains("bounds=-1, 0, -1..1, 2, 1"), all);
        assertTrue(all.contains("feed(IN,front)"), all);
        assertTrue(all.contains("product(OUT,right)"), all);
        assertTrue(all.contains("UNKNOWN_BLOCK"), all);
        List<String> empty = MultiblockCommands.formatList(new MultiblockPatternRegistry.Snapshot(Map.of(), List.of(), 0));
        assertTrue(String.join("\n", empty).contains("none loaded"), empty.toString());
    }

    @Test
    void formatStatusShowsStatePatternCapacityAndDiagnostics()
    {
        MultiblockCommands.StatusView view = new MultiblockCommands.StatusView(
                new BlockPos(1, 2, 3), MultiblockState.BROKEN, "broken", "test:small", "cstr_reactor",
                17500, 123.456, List.of("error MISSING_BLOCK: expected iron"));
        List<String> lines = MultiblockCommands.formatStatus(view);
        String all = String.join("\n", lines);
        assertTrue(all.contains("multiblock controller at 1, 2, 3"), all);
        assertTrue(all.contains("state: broken"), all);
        assertTrue(all.contains("pattern: test:small"), all);
        assertTrue(all.contains("base_kind: cstr_reactor"), all);
        assertTrue(all.contains("capacity: 17500 mL, contents: 123.46 mL"), all);
        assertTrue(all.contains("diagnostic: error MISSING_BLOCK: expected iron"), all);

        MultiblockCommands.StatusView unloaded = new MultiblockCommands.StatusView(
                new BlockPos(0, 0, 0), MultiblockState.UNLOADED, "formed", null, "cstr_reactor", 4000, 0.0,
                List.of());
        String unloadedText = String.join("\n", MultiblockCommands.formatStatus(unloaded));
        assertTrue(unloadedText.contains("state: unloaded (transient; persisted intent formed)"), unloadedText);
        assertTrue(unloadedText.contains("pattern: none"), unloadedText);
        assertTrue(unloadedText.contains("diagnostics: none"), unloadedText);
    }

    @Test
    void formatMatchShowsVerdictCellsAndDiagnosticCoordinates()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        LocalPos origin = new LocalPos(10, 64, -5);
        MultiblockTestSupport.FakeView view = MultiblockTestSupport.buildView(pattern, origin, Dir.SOUTH);
        LocalPos broken = origin.offset(new LocalPos(0, 1, -1));
        view.put(broken, "minecraft:air");
        MultiblockMatch match = MultiblockMatcher.match(pattern, origin, Dir.SOUTH, view);
        List<String> lines = MultiblockCommands.formatMatch(match);
        String all = String.join("\n", lines);
        assertTrue(lines.get(0).contains("MISMATCH"), all);
        assertTrue(lines.get(0).contains("cells=27"), all);
        assertTrue(all.contains("MISSING_BLOCK"), all);
        assertTrue(all.contains("10, 65, -6"), all);
        assertTrue(all.contains("minecraft:iron_block"), all);
    }
}
