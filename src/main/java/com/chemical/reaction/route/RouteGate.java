package com.chemical.reaction.route;

/**
 * V16 one condition gate of one route step: temperature, pressure or catalyst
 * availability.
 *
 * <p>UNVERIFIED is not a pass. It means the caller did not supply that part of
 * the environment, so the gate is honestly unknown instead of assumed
 * satisfied. A step that declares no constraint on an axis is SATISFIED with a
 * note saying so.</p>
 *
 * @param stepId  step identity ({@link RouteStep#displayId()})
 * @param axis    condition axis
 * @param status  satisfied / unsatisfied / unverified
 * @param detail  short human-readable explanation
 */
public record RouteGate(String stepId, Axis axis, Status status, String detail)
{
    /** The three axes the V16 route search can evaluate from its environment. */
    public enum Axis
    {
        TEMPERATURE,
        PRESSURE,
        CATALYSTS;

        public String token()
        {
            return name();
        }
    }

    /**
     * Gate outcome. {@link #SATISFIED} and {@link #UNSATISFIED} are only used
     * when the environment supplied the axis; {@link #UNVERIFIED} otherwise.
     */
    public enum Status
    {
        SATISFIED,
        UNSATISFIED,
        UNVERIFIED;

        public String token()
        {
            return name();
        }

        public boolean satisfied()
        {
            return this == SATISFIED;
        }
    }

    public RouteGate
    {
        if (stepId == null || stepId.isBlank()) throw new IllegalArgumentException("stepId required");
        if (axis == null) throw new IllegalArgumentException("axis required");
        if (status == null) throw new IllegalArgumentException("status required");
        detail = detail == null ? "" : detail.trim();
    }
}
