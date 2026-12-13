package com.chemical.chemistry;

import com.chemical.chemistry.ChallengeBook.Challenge;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.4 challenge book: the three continuous-reading achievements, their
 * interruption rules and the dimension-keyed shared instance.
 *
 * <p>Pure Java: a game time of 20 ticks per second is fed in directly, so a
 * 600 s / 3600 s hold is tested in microseconds without a running server.</p>
 */
class ChallengeBookTest
{
    private static final long STEP = 20L;
    private static final double EPS = 1.0e-9;

    private ChallengeBook book;

    @BeforeEach
    void freshBook()
    {
        ChallengeBook.clearAll();
        book = new ChallengeBook();
    }

    private static void holdConversion(ChallengeBook book, double conversion, long lastTick)
    {
        for (long tick = 0; tick <= lastTick; tick += STEP)
            book.observeConversion(conversion, tick);
    }

    @Test
    void conversionCompletesAfterExactlyTenMinutesOfContinuousReadings()
    {
        holdConversion(book, 0.99, ChallengeBook.CONVERSION_HOLD_TICKS - STEP);
        assertFalse(book.completed(Challenge.CONVERSION_98_10MIN));
        assertTrue(book.progress(Challenge.CONVERSION_98_10MIN) > 0.99);

        book.observeConversion(0.99, ChallengeBook.CONVERSION_HOLD_TICKS);
        assertTrue(book.completed(Challenge.CONVERSION_98_10MIN));
        assertEquals(1.0, book.progress(Challenge.CONVERSION_98_10MIN), EPS);
        assertEquals(ChallengeBook.CONVERSION_HOLD_TICKS,
                book.heldTicks(Challenge.CONVERSION_98_10MIN));
    }

    @Test
    void oneLowConversionReadingResetsTheTimer()
    {
        holdConversion(book, 0.99, 6_000L);
        assertTrue(book.progress(Challenge.CONVERSION_98_10MIN) > 0.0);

        book.observeConversion(0.97, 6_020L);
        assertEquals(0L, book.heldTicks(Challenge.CONVERSION_98_10MIN));
        assertEquals(0.0, book.progress(Challenge.CONVERSION_98_10MIN), EPS);
        assertFalse(book.completed(Challenge.CONVERSION_98_10MIN));
    }

    @Test
    void pressureChallengeNeedsAFullHour()
    {
        for (long tick = 0; tick <= ChallengeBook.PRESSURE_HOLD_TICKS - STEP; tick += STEP)
            book.observePressure(150.0, tick);
        assertFalse(book.completed(Challenge.NO_OVERPRESSURE_1H));

        book.observePressure(150.0, ChallengeBook.PRESSURE_HOLD_TICKS);
        assertTrue(book.completed(Challenge.NO_OVERPRESSURE_1H));
    }

    @Test
    void overpressureAboveTheCeilingResetsThePressureTimer()
    {
        for (long tick = 0; tick <= 10_000L; tick += STEP) book.observePressure(150.0, tick);
        book.observePressure(200.01, 10_020L);
        assertEquals(0L, book.heldTicks(Challenge.NO_OVERPRESSURE_1H));
        assertFalse(book.completed(Challenge.NO_OVERPRESSURE_1H));
    }

    @Test
    void columnDeltaUsesTheMagnitudeAndCompletesAtTwoKelvinOrLess()
    {
        for (long tick = 0; tick <= ChallengeBook.COLUMN_DELTA_HOLD_TICKS; tick += STEP)
            book.observeColumnDelta(-2.0, tick);
        assertTrue(book.completed(Challenge.COLUMN_DT_2K));

        ChallengeBook positive = new ChallengeBook();
        for (long tick = 0; tick <= ChallengeBook.COLUMN_DELTA_HOLD_TICKS; tick += STEP)
            positive.observeColumnDelta(1.9, tick);
        assertTrue(positive.completed(Challenge.COLUMN_DT_2K));
    }

    @Test
    void columnDeltaAboveTwoKelvinBreaksTheRun()
    {
        for (long tick = 0; tick <= 5_000L; tick += STEP) book.observeColumnDelta(1.0, tick);
        book.observeColumnDelta(2.5, 5_020L);
        assertEquals(0L, book.heldTicks(Challenge.COLUMN_DT_2K));
        assertFalse(book.completed(Challenge.COLUMN_DT_2K));
    }

    @Test
    void anObservationGapCountsAsAnInterruption()
    {
        for (long tick = 0; tick <= 5_000L; tick += STEP) book.observeConversion(0.99, tick);
        // no readings for 10 s (chunk unloaded): continuity cannot be proven
        book.observeConversion(0.99, 5_000L + ChallengeBook.MAX_OBSERVATION_GAP_TICKS + STEP);
        assertEquals(0L, book.heldTicks(Challenge.CONVERSION_98_10MIN));
        assertFalse(book.completed(Challenge.CONVERSION_98_10MIN));
    }

    @Test
    void aCompletedChallengeIsNotRevokedByALaterBadReading()
    {
        holdConversion(book, 0.99, ChallengeBook.CONVERSION_HOLD_TICKS);
        book.observeConversion(0.10, ChallengeBook.CONVERSION_HOLD_TICKS + STEP);
        assertTrue(book.completed(Challenge.CONVERSION_98_10MIN));
        assertEquals(1.0, book.progress(Challenge.CONVERSION_98_10MIN), EPS);
    }

    @Test
    void nonFiniteReadingsNeverCountAsSuccess()
    {
        book.observeConversion(Double.NaN, 0L);
        book.observePressure(Double.NaN, 0L);
        book.observeColumnDelta(Double.POSITIVE_INFINITY, 0L);
        for (Challenge challenge : Challenge.values())
        {
            assertEquals(0L, book.heldTicks(challenge));
            assertFalse(book.completed(challenge));
        }
    }

    @Test
    void challengesKeepIndependentTimers()
    {
        for (long tick = 0; tick <= 6_000L; tick += STEP) book.observeConversion(0.99, tick);
        book.observePressure(150.0, 6_000L);
        assertTrue(book.heldTicks(Challenge.CONVERSION_98_10MIN) > 0L);
        assertEquals(0L, book.heldTicks(Challenge.NO_OVERPRESSURE_1H));
        assertEquals(0L, book.heldTicks(Challenge.COLUMN_DT_2K));
        assertEquals(3, book.progress().size());
        assertEquals(0.0, book.progress(Challenge.NO_OVERPRESSURE_1H), EPS);

        for (long tick = 0; tick <= ChallengeBook.PRESSURE_HOLD_TICKS; tick += STEP)
            book.observePressure(150.0, tick);
        assertEquals(java.util.Set.of(Challenge.NO_OVERPRESSURE_1H), book.completed());
    }

    @Test
    void dimensionBooksAreSharedPerKeyAndSeparateAcrossDimensions()
    {
        ChallengeBook overworld = ChallengeBook.forDimension("minecraft:overworld");
        assertSame(overworld, ChallengeBook.forDimension("minecraft:overworld"));
        ChallengeBook nether = ChallengeBook.forDimension("minecraft:the_nether");
        assertNotNull(nether);

        for (long tick = 0; tick <= ChallengeBook.CONVERSION_HOLD_TICKS; tick += STEP)
            overworld.observeConversion(0.99, tick);
        assertTrue(overworld.completed(Challenge.CONVERSION_98_10MIN));
        assertFalse(nether.completed(Challenge.CONVERSION_98_10MIN));

        // a level-less command source still resolves the default book
        assertSame(ChallengeBook.forDimension(null), ChallengeBook.forDimension(""));
        assertSame(ChallengeBook.forDimension(null),
                ChallengeBook.forDimension(ChallengeBook.DEFAULT_DIMENSION));
    }

    @Test
    void describeReportsEveryChallengeAndItsProgress()
    {
        String text = book.describe();
        String[] lines = text.split("\n");
        assertEquals(3, lines.length);
        for (Challenge challenge : Challenge.values())
            assertTrue(text.contains(challenge.name()), challenge.name());
        assertTrue(text.contains("0/12000 ticks"));
        assertTrue(text.contains("0/72000 ticks"));

        holdConversion(book, 0.99, ChallengeBook.CONVERSION_HOLD_TICKS);
        text = book.describe();
        assertTrue(text.contains("completed"));
        assertTrue(text.contains(Challenge.CONVERSION_98_10MIN.name() + ": completed"));
    }

    @Test
    void bothLanguagesCarryTheNineChallengeKeys() throws IOException
    {
        for (String language : List.of("en_us", "zh_cn"))
        {
            JsonObject lang = lang(language);
            for (Challenge challenge : Challenge.values())
            {
                assertTrue(lang.has(challenge.nameKey()),
                        language + ": missing " + challenge.nameKey());
                assertFalse(lang.get(challenge.nameKey()).getAsString().isBlank());
                assertTrue(lang.has(challenge.progressKey()),
                        language + ": missing " + challenge.progressKey());
                assertTrue(lang.get(challenge.progressKey()).getAsString().contains("%s"),
                        language + ": " + challenge.progressKey() + " needs a %s placeholder");
                assertTrue(lang.has(challenge.completedKey()),
                        language + ": missing " + challenge.completedKey());
                assertTrue(lang.get(challenge.completedKey()).getAsString().contains("%s"),
                        language + ": " + challenge.completedKey() + " needs a %s placeholder");
            }
        }
    }

    private static JsonObject lang(String language) throws IOException
    {
        Path directory = langDirectory();
        String json = Files.readString(directory.resolve(language + ".json"),
                StandardCharsets.UTF_8);
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static Path langDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "assets", "chemical", "lang");
        if (Files.isDirectory(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/resources/assets/chemical/lang");
            if (Files.isDirectory(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate assets/chemical/lang from "
                + Path.of("").toAbsolutePath());
    }
}
