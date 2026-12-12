package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V6 challenge mode: the shipped data file is disabled so the standard balance
 * (and every existing test) is untouched; switching the mode on applies the
 * configured 1.5x blast radius and 0.9x yield factor.
 */
class ChallengeModeTest
{
    private static final double EPS = 1e-9;

    @BeforeEach
    @AfterEach
    void restoreShippedDefaults()
    {
        ChallengeMode.resetForTests();
    }

    @Test
    void shippedConfigIsDisabledAndKeepsTheStandardBalance()
    {
        ChallengeMode.reload();
        assertFalse(ChallengeMode.isEnabled(), "challenge mode must ship disabled");
        assertEquals(1.0, ChallengeMode.explosionMultiplier(), EPS,
                "a disabled challenge never changes the blast radius");
        assertEquals(1.0, ChallengeMode.yieldFactor(), EPS,
                "a disabled challenge never penalises the yield");
        // the configured values are still readable for diagnostics
        assertEquals(1.5, ChallengeMode.configuredExplosionMultiplier(), EPS);
        assertEquals(0.1, ChallengeMode.configuredYieldPenalty(), EPS);
    }

    @Test
    void enabledModeAppliesTheConfiguredBlastAndYieldMultipliers()
    {
        ChallengeMode.setEnabled(true);
        assertTrue(ChallengeMode.isEnabled());
        assertEquals(1.5, ChallengeMode.explosionMultiplier(), EPS);
        assertEquals(0.9, ChallengeMode.yieldFactor(), EPS);
        // the pure radius hook ExplosionSafety uses: 2 blocks -> 3 blocks
        assertEquals(3.0, ExplosionSafety.challengeRadius(2.0), EPS);
    }

    @Test
    void disabledModeLeavesRadiusAndYieldUntouched()
    {
        assertEquals(2.0, ExplosionSafety.challengeRadius(2.0), EPS);
        assertEquals(1.0, ChallengeMode.yieldFactor(), EPS);
    }

    @Test
    void configuredValuesAreClampedIntoTheSafeRange()
    {
        assertEquals(1.0, ChallengeMode.clampExplosionMultiplier(0.5), EPS,
                "a challenge may never shrink an accident blast");
        assertEquals(4.0, ChallengeMode.clampExplosionMultiplier(99.0), EPS);
        assertEquals(1.5, ChallengeMode.clampExplosionMultiplier(Double.NaN), EPS);
        assertEquals(0.0, ChallengeMode.clampYieldPenalty(-1.0), EPS);
        assertEquals(0.9, ChallengeMode.clampYieldPenalty(5.0), EPS);
        assertEquals(0.1, ChallengeMode.clampYieldPenalty(Double.NaN), EPS);
    }
}
