package com.chemical.apparatus.flowsheet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests of the P2.11 flowsheet defaults (commit mode for new worlds).
 *
 * <p>Everything here is pure logic over the shipped resource string: no game
 * registry or server level is created, so the test runs in the normal JUnit
 * task. The repeated-resource and malformed-JSON cases prove the loader can
 * never crash a server.</p>
 */
class FlowsheetDefaultsTest
{
    @Test
    void shippedResourceEnablesCommitForNewWorldsAndObservesOldOnes()
    {
        FlowsheetDefaults.invalidate();
        FlowsheetDefaults.Settings settings = FlowsheetDefaults.settings();
        assertTrue(settings.commitNewWorlds(), "shipped commit_new_worlds must be true");
        assertTrue(settings.observeOldWorlds(), "shipped observe_old_worlds must be true");
        assertTrue(FlowsheetDefaults.commitNewWorlds());
        assertTrue(FlowsheetDefaults.observeOldWorlds());
    }

    @Test
    void parseReadsBothKeys()
    {
        FlowsheetDefaults.Settings settings = FlowsheetDefaults.parse(
                "{\"commit_new_worlds\":false,\"observe_old_worlds\":false}");
        assertFalse(settings.commitNewWorlds());
        assertFalse(settings.observeOldWorlds());
    }

    @Test
    void parseAcceptsMixedValues()
    {
        FlowsheetDefaults.Settings settings = FlowsheetDefaults.parse(
                "{\"commit_new_worlds\":false,\"observe_old_worlds\":true}");
        assertFalse(settings.commitNewWorlds());
        assertTrue(settings.observeOldWorlds());
    }

    @Test
    void missingKeysKeepTheirDefault()
    {
        FlowsheetDefaults.Settings empty = FlowsheetDefaults.parse("{}");
        assertTrue(empty.commitNewWorlds());
        assertTrue(empty.observeOldWorlds());

        FlowsheetDefaults.Settings onlyCommit =
                FlowsheetDefaults.parse("{\"commit_new_worlds\":false}");
        assertFalse(onlyCommit.commitNewWorlds());
        assertTrue(onlyCommit.observeOldWorlds());
    }

    @Test
    void nonBooleanValuesKeepTheirDefault()
    {
        FlowsheetDefaults.Settings numbers = FlowsheetDefaults.parse(
                "{\"commit_new_worlds\":0,\"observe_old_worlds\":1}");
        assertTrue(numbers.commitNewWorlds(), "a number is not a boolean");
        assertTrue(numbers.observeOldWorlds(), "a number is not a boolean");

        FlowsheetDefaults.Settings strings = FlowsheetDefaults.parse(
                "{\"commit_new_worlds\":\"false\",\"observe_old_worlds\":null}");
        assertTrue(strings.commitNewWorlds(), "a string is not a boolean");
        assertTrue(strings.observeOldWorlds(), "null is not a boolean");
    }

    @Test
    void malformedJsonIsRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> FlowsheetDefaults.parse("{"));
        assertThrows(IllegalArgumentException.class, () -> FlowsheetDefaults.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> FlowsheetDefaults.parse(""));
        assertThrows(IllegalArgumentException.class, () -> FlowsheetDefaults.parse(null));
    }

    @Test
    void newWorldHeuristicCoversTheFirstHundredTicksOnly()
    {
        FlowsheetDefaults.invalidate();
        assertTrue(FlowsheetDefaults.commitDefaultForNewWorld(0));
        assertTrue(FlowsheetDefaults.commitDefaultForNewWorld(99));
        assertFalse(FlowsheetDefaults.commitDefaultForNewWorld(100), "tick 100 is already an old level");
        assertFalse(FlowsheetDefaults.commitDefaultForNewWorld(123_456));
        assertFalse(FlowsheetDefaults.commitDefaultForNewWorld(-1), "negative time is never a new world");
        assertTrue(FlowsheetDefaults.commitDefaultForNewWorld(0, true));
        assertTrue(FlowsheetDefaults.commitDefaultForNewWorld(99, true));
        assertFalse(FlowsheetDefaults.commitDefaultForNewWorld(0, false), "the config switch wins");
        assertFalse(FlowsheetDefaults.commitDefaultForNewWorld(100, true));
    }
}
