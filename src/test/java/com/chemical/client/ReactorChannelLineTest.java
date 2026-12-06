package com.chemical.client;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.reaction.Reaction;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9 reactor advanced channel row: the server keeps the full condition window
 * in the update tag (temperature, solvent, pH, functional groups, catalyst,
 * poison, regeneration, phase) and the client compacts it for the 176 px row.
 *
 * <p>The bug being fixed was a display-only one: the panel prepended the
 * catalyst activity and rendered the whole synced text incl.
 * {@code groups=aromatic}, so both competing channels were clipped into the
 * same {@code "grou..."} line. The server text must keep every field because the
 * server self-tests and diagnostics read it; the tests below pin both sides:
 * full server format and compact client format that drops the functional-group
 * label and keeps the distinguishing temperature/pH/catalyst window first.</p>
 */
class ReactorChannelLineTest
{
    private static final String ACTIVITY_EN = "catalyst 100%";
    private static final String ACTIVITY_ZH = "催化剂 100%";

    private static Path dataDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from "
                + Path.of("").toAbsolutePath());
    }

    private static List<String> groups(JsonObject conditions)
    {
        if (!conditions.has("functional_groups")) return List.of();
        List<String> groups = new ArrayList<>();
        JsonArray array = conditions.getAsJsonArray("functional_groups");
        array.forEach(element -> groups.add(element.getAsString()));
        return groups;
    }

    private static Reaction.ChannelConditions fullConditions()
    {
        return new Reaction.ChannelConditions(
                List.of("ethanol"), 2.0, 3.0, List.of("aromatic", "carboxyl"), 15.0, 95.0, 0.25,
                List.of("sulfur"), List.of("platinum"), Reaction.ChannelConditions.Phase.LIQUID);
    }

    @Test
    void serverConditionTextKeepsEveryDeclaredField()
    {
        Reaction.ChannelConditions window = new Reaction.ChannelConditions(
                List.of(), 0.0, 14.0, List.of(), 15.0, 95.0, 0.25,
                List.of(), List.of(), Reaction.ChannelConditions.Phase.ANY);
        assertEquals("T 15-95 C · catalyst>=25%", VesselBlockEntity.channelConditionText(window));

        String everything = VesselBlockEntity.channelConditionText(fullConditions());
        assertEquals("T 15-95 C · solvent=ethanol · pH 2.0-3.0 · groups=aromatic,carboxyl"
                + " · catalyst>=25% · poison=sulfur · regen=platinum · phase=liquid", everything);
        // the server text is the diagnostic source: no field may be dropped
        assertTrue(everything.contains("groups=aromatic,carboxyl"), everything);
        assertTrue(everything.contains("solvent=ethanol"), everything);
        assertTrue(everything.contains("poison=sulfur"), everything);
        assertTrue(everything.contains("regen=platinum"), everything);
        assertTrue(everything.contains("phase=liquid"), everything);
        assertTrue(everything.contains("pH 2.0-3.0"), everything);

        // one unbounded end is rendered with an inequality
        assertEquals("T >=40 C", VesselBlockEntity.channelConditionText(
                new Reaction.ChannelConditions(List.of(), 0.0, 14.0, List.of(), 40.0,
                        Reaction.ChannelConditions.MAX_TEMPERATURE_C, 0.0, List.of(), List.of(),
                        Reaction.ChannelConditions.Phase.ANY)));
        assertEquals("T <=110 C", VesselBlockEntity.channelConditionText(
                new Reaction.ChannelConditions(List.of(), 0.0, 14.0, List.of(),
                        Reaction.ChannelConditions.MIN_TEMPERATURE_C, 110.0, 0.0, List.of(),
                        List.of(), Reaction.ChannelConditions.Phase.ANY)));
        assertEquals("", VesselBlockEntity.channelConditionText(Reaction.ChannelConditions.ANY));
    }

    @Test
    void clientDisplayCompactsAndDropsFunctionalGroups()
    {
        // legacy layout: groups label was the part that clipped both channels
        assertEquals("T15-95C · c25%", ReactorScreen.compactConditions(
                "T 15-95 C · groups=aromatic · catalyst>=25%"));
        // full server text keeps every field but the display drops only groups
        String display = ReactorScreen.compactConditions(VesselBlockEntity.channelConditionText(
                fullConditions()));
        assertEquals("T15-95C · solv=ethanol · pH2.0-3.0 · c25% · poison=sulfur"
                + " · regen=platinum · phase=liquid", display);
        assertFalse(display.contains("groups"), display);
        assertFalse(display.contains("solvent="), display);
        assertFalse(display.contains("catalyst>="), display);
        assertFalse(display.contains("cat>="), display);
        assertTrue(display.contains("c25%"), display);
        assertTrue(display.length() <= 96, "display text must stay short: " + display);

        // both unbounded forms compact as well
        assertEquals("T>=40C", ReactorScreen.compactConditions("T >=40 C"));
        assertEquals("T<=110C", ReactorScreen.compactConditions("T <=110 C"));
        assertEquals("pH4.0-5.5 · phase=aqueous",
                ReactorScreen.compactConditions("pH 4.0-5.5 · phase=aqueous"));
        // very old field name and group-only windows disappear completely
        assertEquals("T25-110C",
                ReactorScreen.compactConditions("T 25-110 C · functional_groups=[aromatic]"));
        assertEquals("", ReactorScreen.compactConditions("functional_groups=[aromatic]"));
        assertEquals("", ReactorScreen.compactConditions("groups=hydroxyl,amine"));
        assertEquals("", ReactorScreen.compactConditions(null));
        assertEquals("", ReactorScreen.compactConditions("   "));
    }

    @Test
    void clientDetailLineComposesActivityWithTheCompactWindow()
    {
        assertEquals("catalyst 100% · T15-95C · c25%",
                ReactorScreen.channelDetailLine(ACTIVITY_EN,
                        "T 15-95 C · groups=aromatic · catalyst>=25%"));
        assertEquals(ACTIVITY_EN, ReactorScreen.channelDetailLine(ACTIVITY_EN, ""));
        assertEquals(ACTIVITY_EN, ReactorScreen.channelDetailLine(ACTIVITY_EN, null));
        assertEquals("T15-95C", ReactorScreen.channelDetailLine("", "T 15-95 C"));
        assertEquals(ACTIVITY_EN, ReactorScreen.channelDetailLine(ACTIVITY_EN, "groups=aromatic"));
    }

    @Test
    void shippedCompetingChannelsStayDistinguishableInTheClippedPrefix() throws Exception
    {
        JsonObject root = JsonParser.parseString(Files.readString(
                        dataDirectory().resolve("reactions/p36_multichannel.json"),
                        StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject reaction = null;
        for (var element : root.getAsJsonArray("reactions"))
        {
            JsonObject candidate = element.getAsJsonObject();
            if ("p36_toluene_nitration_o_p".equals(candidate.get("id").getAsString()))
            {
                reaction = candidate;
                break;
            }
        }
        assertNotNull(reaction, "the shipped toluene nitration reaction must exist");
        JsonArray channels = reaction.getAsJsonArray("channels");
        assertEquals(2, channels.size());
        String[] serverTexts = new String[channels.size()];
        String[] detailLinesEn = new String[channels.size()];
        String[] detailLinesZh = new String[channels.size()];
        for (int index = 0; index < channels.size(); index++)
        {
            JsonObject channel = channels.get(index).getAsJsonObject();
            JsonObject conditions = channel.getAsJsonObject("conditions");
            JsonArray temperatures = conditions.getAsJsonArray("temperature_c");
            Reaction.ChannelConditions value = new Reaction.ChannelConditions(
                    List.of(), 0.0, 14.0, groups(conditions),
                    temperatures.get(0).getAsDouble(), temperatures.get(1).getAsDouble(),
                    conditions.has("min_catalyst_activity")
                            ? conditions.get("min_catalyst_activity").getAsDouble() : 0.0,
                    List.of(), List.of(), Reaction.ChannelConditions.Phase.ANY);
            serverTexts[index] = VesselBlockEntity.channelConditionText(value);
            detailLinesEn[index] = ReactorScreen.channelDetailLine(ACTIVITY_EN, serverTexts[index]);
            detailLinesZh[index] = ReactorScreen.channelDetailLine(ACTIVITY_ZH, serverTexts[index]);
            // the server keeps the full field set ...
            assertTrue(serverTexts[index].contains("groups=aromatic"), serverTexts[index]);
            assertTrue(serverTexts[index].contains("T "), serverTexts[index]);
            // ... while the client row drops only the groups label
            assertFalse(detailLinesEn[index].contains("groups"), detailLinesEn[index]);
        }
        // real windows: ortho 15-95 C, para 25-110 C
        assertTrue(serverTexts[0].startsWith("T 15-95 C"), serverTexts[0]);
        assertTrue(serverTexts[1].startsWith("T 25-110 C"), serverTexts[1]);
        assertEquals("catalyst 100% · T15-95C · c25%", detailLinesEn[0]);
        assertEquals("catalyst 100% · T25-110C · c25%", detailLinesEn[1]);
        // the panel clips the detail line after roughly 28 ASCII / 22 CJK glyphs;
        // both visible prefixes must already differ (the old text showed "grou..."
        // for both channels)
        assertNotEquals(detailLinesEn[0].substring(0, Math.min(28, detailLinesEn[0].length())),
                detailLinesEn[1].substring(0, Math.min(28, detailLinesEn[1].length())));
        assertNotEquals(detailLinesZh[0].substring(0, Math.min(22, detailLinesZh[0].length())),
                detailLinesZh[1].substring(0, Math.min(22, detailLinesZh[1].length())));
        assertFalse(String.join("\n", detailLinesEn).contains("grou"),
                "no channel line may be clipped into 'grou...' any more");
    }
}
