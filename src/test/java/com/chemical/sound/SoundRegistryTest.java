package com.chemical.sound;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.7 audible feedback: the three sound events and their resources.
 *
 * <p>The deferred registry itself cannot be inspected in a plain JUnit JVM:
 * constructing {@code ChemicalRegistries} touches the Forge registries, which
 * require the FML game bootstrap (the vanilla one alone stops in Forge's
 * network hooks). The test therefore stays static: it asserts the three ids in
 * the registration source, the {@code sounds.json} events, the subtitles in
 * both languages and that every entry reuses a vanilla event, so V10.7 ships
 * no binary audio file.</p>
 */
class SoundRegistryTest
{
    private static final List<String> IDS = List.of("pump_running", "boiling", "leak_hiss");
    private static final List<String> LANGUAGES = List.of("en_us", "zh_cn");

    private static Path assetsDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "assets", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/resources/assets/chemical");
            if (Files.isDirectory(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate assets/chemical from "
                + Path.of("").toAbsolutePath());
    }

    private static Path mainSource(String relative)
    {
        Path direct = Path.of("src", "main", "java", relative);
        if (Files.isRegularFile(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/java").resolve(relative);
            if (Files.isRegularFile(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    private static JsonObject json(String relative) throws IOException
    {
        String text = Files.readString(assetsDirectory().resolve(relative), StandardCharsets.UTF_8);
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void registriesSourceDeclaresTheThreeVariableRangeEvents() throws Exception
    {
        String source = Files.readString(mainSource("com/chemical/ChemicalRegistries.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("DeferredRegister<SoundEvent> SOUND_EVENTS"), "declared SOUND_EVENTS");
        for (String id : IDS)
        {
            assertTrue(source.contains("SOUND_EVENTS.register(\"" + id + "\""),
                    "registration of " + id);
        }
        assertTrue(source.contains("SoundEvent.createVariableRangeEvent(new ResourceLocation("),
                "the events must be variable-range events");
        String mod = Files.readString(mainSource("com/chemical/ChemicalMod.java"), StandardCharsets.UTF_8);
        assertTrue(mod.contains("ChemicalRegistries.SOUND_EVENTS.register(bus)"),
                "the sound registry must be attached to the mod bus");
    }

    @Test
    void soundsJsonDeclaresTheThreeEventsWithSubtitles() throws Exception
    {
        JsonObject sounds = json("sounds.json");
        assertEquals(Set.copyOf(IDS), sounds.keySet());
        for (String id : IDS)
        {
            JsonObject event = sounds.getAsJsonObject(id);
            assertTrue(event.has("subtitle"), id + " has no subtitle");
            assertFalse(event.get("subtitle").getAsString().isBlank(), id + " subtitle is blank");
            JsonArray entries = event.getAsJsonArray("sounds");
            assertNotNull(entries, id + " has no sounds array");
            assertFalse(entries.isEmpty(), id + " has an empty sounds array");
            for (int i = 0; i < entries.size(); i++)
            {
                JsonObject entry = entries.get(i).getAsJsonObject();
                assertTrue(entry.has("name"), id + " sound entry " + i + " has no name");
                assertEquals("event", entry.has("type") ? entry.get("type").getAsString() : "file",
                        id + " sound entry " + i + " must reference a vanilla event, not a file");
                assertTrue(entry.get("name").getAsString().startsWith("minecraft:"),
                        id + " sound entry " + i + " must reuse a vanilla sound");
            }
        }
    }

    @Test
    void subtitlesExistInBothLanguages() throws Exception
    {
        JsonObject sounds = json("sounds.json");
        for (String language : LANGUAGES)
        {
            JsonObject lang = json("lang/" + language + ".json");
            for (String id : IDS)
            {
                String key = sounds.getAsJsonObject(id).get("subtitle").getAsString();
                assertTrue(key.startsWith("chemical.subtitle."), language + ": subtitle key " + key);
                assertTrue(lang.has(key), language + ": missing subtitle key " + key);
                assertFalse(lang.get(key).getAsString().isBlank(), language + ": blank " + key);
            }
        }
    }

    @Test
    void noBinaryAudioFileWasAdded() throws Exception
    {
        Path sounds = assetsDirectory().resolve("sounds");
        if (!Files.isDirectory(sounds)) return;
        try (Stream<Path> files = Files.walk(sounds))
        {
            List<Path> ogg = files.filter(Files::isRegularFile).collect(Collectors.toList());
            assertTrue(ogg.isEmpty(), "V10.7 adds no binary audio file, found " + ogg);
        }
    }
}
