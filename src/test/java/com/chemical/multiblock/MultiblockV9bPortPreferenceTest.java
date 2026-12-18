package com.chemical.multiblock;

import com.chemical.core.flowsheet.DistillationPortPreferences;
import com.chemical.core.flowsheet.DistillationPortPreferences.Ports;
import com.chemical.core.multiblock.Dir;
import com.chemical.core.multiblock.MultiblockPattern;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * V9-b distillation port preferences: semantic distillate/bottoms names win over
 * the legacy up/down face names, while a single-block column keeps its V9-a
 * routing exactly.
 */
class MultiblockV9bPortPreferenceTest
{
    private static Set<String> keys(String... keys)
    {
        return new LinkedHashSet<>(List.of(keys));
    }

    @Test
    void semanticDistillateWinsOverLegacyUp()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("up", "distillate", "down", "bottoms"), "north");
        assertEquals("distillate", ports.distillate());
        assertEquals("bottoms", ports.bottoms());
    }

    @Test
    void semanticDistillateWinsEvenWithoutBottoms()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("up", "distillate", "down"), "north");
        assertEquals("distillate", ports.distillate());
        assertEquals("down", ports.bottoms());
    }

    @Test
    void semanticBottomsWinsOverLegacyDown()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("up", "down", "bottoms"), "east");
        assertEquals("up", ports.distillate());
        assertEquals("bottoms", ports.bottoms());
    }

    @Test
    void towerSemanticPortsResolveToThemselves()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("distillate", "bottoms"), "south");
        assertEquals("distillate", ports.distillate());
        assertEquals("bottoms", ports.bottoms());
    }

    @Test
    void legacySingleBlockUpDownRoutingIsUnchangedForEveryFacing()
    {
        for (String facing : new String[]{"north", "east", "south", "west"})
        {
            Ports ports = DistillationPortPreferences.resolve(keys("up", "down"), facing);
            assertEquals("up", ports.distillate(), "distillate " + facing);
            assertEquals("down", ports.bottoms(), "bottoms " + facing);
        }
    }

    @Test
    void legacyColumnWithOnlyUpAndSidePortsKeepsTheOldOrder()
    {
        assertEquals("up", DistillationPortPreferences.distillatePort(keys("up", "east", "west"), "north"));
        assertEquals("east", DistillationPortPreferences.bottomsPort(keys("up", "east", "west"), "north"));
        assertEquals("west", DistillationPortPreferences.bottomsPort(keys("up", "west"), "south"));
    }

    @Test
    void facingStillBeatsTheOtherHorizontalFaces()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("north", "east"), "north");
        assertEquals("north", ports.distillate(), "facing is the first legacy fallback");
        assertEquals("east", ports.bottoms());
    }

    @Test
    void semanticPortsBeatTheFacingFallback()
    {
        for (Dir facing : new Dir[]{Dir.NORTH, Dir.EAST, Dir.SOUTH, Dir.WEST})
        {
            String name = facing.name().toLowerCase(java.util.Locale.ROOT);
            Ports ports = DistillationPortPreferences.resolve(keys("distillate", "bottoms", name), name);
            assertEquals("distillate", ports.distillate(), "facing " + name);
            assertEquals("bottoms", ports.bottoms(), "facing " + name);
        }
    }

    @Test
    void aSingleOutputIsUsedOnceAndNeverBothWays()
    {
        assertEquals("up", DistillationPortPreferences.distillatePort(keys("up"), "north"));
        assertNull(DistillationPortPreferences.bottomsPort(keys("up"), "north"));
        assertEquals("down", DistillationPortPreferences.distillatePort(keys("down"), "north"));
        assertNull(DistillationPortPreferences.bottomsPort(keys("down"), "north"));
        assertEquals("distillate", DistillationPortPreferences.distillatePort(keys("distillate"), "north"));
        assertNull(DistillationPortPreferences.bottomsPort(keys("distillate"), "north"));
    }

    @Test
    void emptyOutputsHaveNoPorts()
    {
        assertEquals(new Ports(null, null), DistillationPortPreferences.resolve(Set.of(), "north"));
        assertEquals(new Ports(null, null), DistillationPortPreferences.resolve(null, "north"));
    }

    @Test
    void unknownOutputKeysFallBackToTheirSortedOrder()
    {
        Ports ports = DistillationPortPreferences.resolve(keys("zeta", "alpha"), "north");
        assertEquals("alpha", ports.distillate());
        assertEquals("zeta", ports.bottoms());
    }

    @Test
    void identicalResolvedKeysNeverRouteBothProductsToTheSamePort()
    {
        // only the legacy bottoms name: bottoms takes it, distillate stays empty
        Ports ports = DistillationPortPreferences.resolve(keys("bottoms"), "north");
        assertNull(ports.distillate());
        assertEquals("bottoms", ports.bottoms());
        // two faces that collide only through the facing fallback
        Ports collision = DistillationPortPreferences.resolve(keys("north", "up"), "north");
        assertEquals("up", collision.distillate());
        assertEquals("north", collision.bottoms());
        assertEquals(false, collision.bottoms().equals(collision.distillate()));
    }

    @Test
    void towerOutputPortsFeedThePreferenceRulesForEveryFacing()
    {
        try
        {
            MultiblockPattern tower = MultiblockTestSupport.pattern(Files.readString(
                    MultiblockTestSupport.resource("data/chemical/multiblocks/distillation_tower.json")),
                    "chemical:distillation_tower");
            Set<String> outputs = new LinkedHashSet<>();
            for (MultiblockPattern.Port port : tower.ports())
                if (port.direction() == com.chemical.core.flowsheet.FlowsheetApi.PortDirection.OUT)
                    outputs.add(port.name());
            assertEquals(keys("distillate", "bottoms"), outputs);
            for (Dir facing : new Dir[]{Dir.NORTH, Dir.EAST, Dir.SOUTH, Dir.WEST})
            {
                Ports ports = DistillationPortPreferences.resolve(outputs, facing.name().toLowerCase(java.util.Locale.ROOT));
                assertEquals("distillate", ports.distillate(), "facing " + facing);
                assertEquals("bottoms", ports.bottoms(), "facing " + facing);
            }
        }
        catch (IOException exception)
        {
            throw new AssertionError(exception);
        }
    }
}
