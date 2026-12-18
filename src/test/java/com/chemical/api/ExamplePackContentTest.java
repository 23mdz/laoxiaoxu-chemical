package com.chemical.api;

import com.chemical.content.ContentPack;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that the example pack also works through the game's existing
 * content-pack loader: the same {@code content_pack.json}, {@code substances.json}
 * and {@code reactions.json} are real content, not a parallel format.
 */
class ExamplePackContentTest
{
    @Test
    void contentPackLoaderReadsTheExamplePack()
    {
        Path dir = ExamplePackTestSupport.examplePack();
        ContentPack pack = ContentPack.load(dir);
        assertEquals(3, pack.manifest().schemaVersion());
        assertEquals(2, pack.substances().size());
        assertTrue(pack.substances().stream()
                        .anyMatch(loaded -> loaded.substance().id().equals("examplepack:demo_coolant")),
                () -> pack.substances().toString());
        assertTrue(pack.substances().stream()
                        .anyMatch(loaded -> loaded.substance().id().equals("examplepack:demo_coolant_vapor")),
                () -> pack.substances().toString());
        assertTrue(pack.substances().stream()
                        .anyMatch(loaded -> loaded.substance().formula().equals("C3H8O2")),
                () -> pack.substances().toString());
        assertEquals(1, pack.reactions().size());
        assertEquals("examplepack:demo_coolant_vaporization", pack.reactions().get(0).id());
        assertTrue(pack.warnings().isEmpty(), pack.warnings()::toString);
    }
}
