package com.chemical.chemistry;

import java.util.OptionalDouble;

/**
 * Titration endpoint detection. A drop that carries the numeric pH across the
 * target marks the endpoint. The default target is 7.0 (strong acid + strong
 * base); indicator-specific targets can be passed explicitly.
 */
public final class Titration
{
    public static final double STRONG_ACID_BASE_TARGET = 7.0;

    private Titration()
    {
    }

    /**
     * Returns the new pH when the addition crossed the target, empty otherwise.
     * Requires both sides to be aqueous (a numeric pH exists).
     */
    public static OptionalDouble endpointCrossing(OptionalDouble before, OptionalDouble after, double target)
    {
        if (before.isEmpty() || after.isEmpty()) return OptionalDouble.empty();
        double b = before.getAsDouble();
        double a = after.getAsDouble();
        boolean crossed = (b < target && a >= target) || (b > target && a <= target);
        return crossed ? OptionalDouble.of(a) : OptionalDouble.empty();
    }

    /**
     * One burette titration: accumulates the delivered volume and remembers the
     * first drop that crossed the endpoint together with the consumed volume at
     * that drop.
     *
     * <p>P4.3 metrology: the interaction path already reports the volume of a
     * single 1 mL addition, but a titration result is the <em>cumulative</em>
     * volume up to the endpoint. Keeping the accumulation here (and not in the
     * block entity) makes the readout a pure function of the drops the player
     * delivered, so it can be replayed by the JUnit test without a level.</p>
     */
    public static final class Session
    {
        private final double target;
        private double deliveredMl;
        private OptionalDouble endpointMl = OptionalDouble.empty();
        private OptionalDouble endpointPh = OptionalDouble.empty();

        public Session(double target)
        {
            this.target = target;
        }

        /** Strong-acid/strong-base titration (target pH 7.0). */
        public Session()
        {
            this(STRONG_ACID_BASE_TARGET);
        }

        /**
         * Records one addition and returns the endpoint pH when this drop
         * crossed the target (empty otherwise, including for a drop after the
         * endpoint). A non-positive or non-finite volume contributes nothing.
         */
        public OptionalDouble deliver(double millilitres, OptionalDouble before, OptionalDouble after)
        {
            if (Double.isFinite(millilitres) && millilitres > 0) deliveredMl += millilitres;
            OptionalDouble hit = endpointCrossing(before, after, target);
            if (hit.isPresent() && endpointMl.isEmpty())
            {
                endpointMl = OptionalDouble.of(deliveredMl);
                endpointPh = hit;
            }
            return hit;
        }

        /** Total volume delivered so far, millilitres. */
        public double deliveredMl()
        {
            return deliveredMl;
        }

        /** Consumed volume at the first endpoint crossing, or empty before it. */
        public OptionalDouble endpointMl()
        {
            return endpointMl;
        }

        /** pH at the first endpoint crossing, or empty before it. */
        public OptionalDouble endpointPh()
        {
            return endpointPh;
        }

        public boolean reached()
        {
            return endpointMl.isPresent();
        }

        public double target()
        {
            return target;
        }
    }
}
