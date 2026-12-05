package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One kinetic step of a route: a legacy single-channel reaction, one channel of
 * a multi-channel reaction, or the reverse elementary step of a reversible one.
 *
 * <p>The browser builds these from the reaction data only. A step that runs
 * backwards is exposed as a separate immutable value with its effective
 * stoichiometry, so a route never relies on a fixed direction: the reverse of
 * esterification really consumes the ester and produces the acid + alcohol.</p>
 *
 * @param reactionId  parent reaction id
 * @param channelId   channel id, or {@code null} for a legacy single-channel reaction
 * @param nameEn      English display name of the reaction/channel
 * @param nameZh      Chinese display name of the reaction/channel
 * @param direction   forward or reverse elementary step
 * @param inputs      effective reactants (reverse: the reaction outputs)
 * @param outputs     effective products (reverse: the reaction inputs)
 * @param catalysts   catalyst charges the step needs
 * @param enthalpyKj  reaction enthalpy as written (reverse: sign flipped)
 * @param conditions  normalised environment window
 */
public record RouteStep(
        String reactionId,
        String channelId,
        String nameEn,
        String nameZh,
        Direction direction,
        boolean reversible,
        List<Reaction.Amount> inputs,
        List<Reaction.Amount> outputs,
        List<Reaction.Catalyst> catalysts,
        double enthalpyKj,
        RouteConditions conditions)
{
    /** Direction of the elementary step that produces the routed species. */
    public enum Direction
    {
        FORWARD,
        REVERSE
    }

    public RouteStep
    {
        if (reactionId == null || reactionId.isBlank()) throw new IllegalArgumentException("reactionId required");
        nameEn = nameEn == null || nameEn.isBlank() ? reactionId : nameEn;
        nameZh = nameZh == null || nameZh.isBlank() ? nameEn : nameZh;
        direction = direction == null ? Direction.FORWARD : direction;
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        catalysts = catalysts == null ? List.of() : List.copyOf(catalysts);
        conditions = conditions == null ? RouteConditions.NONE : conditions;
    }

    /** Forward step of a legacy single-channel reaction. */
    public static RouteStep forward(Reaction reaction)
    {
        return build(reaction, null, Direction.FORWARD);
    }

    /** Forward step of one channel. */
    public static RouteStep forward(Reaction reaction, Reaction.Channel channel)
    {
        return build(reaction, channel, Direction.FORWARD);
    }

    /**
     * Reverse elementary step of a reversible reaction/channel.
     *
     * @throws IllegalArgumentException when the entry is not reversible
     */
    public static RouteStep reverse(Reaction reaction, Reaction.Channel channel)
    {
        boolean reversible = channel == null
                ? reaction.kinetics() != null && reaction.kinetics().reversible()
                : channel.reversible();
        if (!reversible)
            throw new IllegalArgumentException((channel == null ? reaction.id() : reaction.id() + "#" + channel.id())
                    + " is not reversible");
        return build(reaction, channel, Direction.REVERSE);
    }

    private static RouteStep build(Reaction reaction, Reaction.Channel channel, Direction direction)
    {
        List<Reaction.Amount> forwardInputs = channel == null ? reaction.inputs() : channel.inputs();
        List<Reaction.Amount> forwardOutputs = channel == null ? reaction.outputs() : channel.outputs();
        List<Reaction.Catalyst> catalystSpecs = channel == null
                ? catalystsOf(reaction) : channel.catalysts();
        double enthalpy = channel == null ? reaction.enthalpyKj() : channel.enthalpyKj();
        RouteConditions conditions = channel == null
                ? RouteConditions.of(reaction) : RouteConditions.ofChannel(reaction, channel);
        boolean reverse = direction == Direction.REVERSE;
        boolean declaredReversible = channel == null
                ? reaction.kinetics() != null && reaction.kinetics().reversible()
                : channel.reversible();
        return new RouteStep(reaction.id(), channel == null ? null : channel.id(),
                channel == null ? reaction.nameEn() : channel.nameEn(),
                channel == null ? reaction.nameZh() : channel.nameZh(),
                direction,
                !reverse && declaredReversible,
                reverse ? forwardOutputs : forwardInputs,
                reverse ? forwardInputs : forwardOutputs,
                catalystSpecs,
                reverse ? -enthalpy : enthalpy,
                conditions);
    }

    /** Reaction catalysts keep the legacy {@code catalysts} list next to the specs; use whichever is filled. */
    private static List<Reaction.Catalyst> catalystsOf(Reaction reaction)
    {
        if (!reaction.catalystSpecs().isEmpty()) return reaction.catalystSpecs();
        List<Reaction.Catalyst> out = new ArrayList<>();
        for (Reaction.Amount amount : reaction.catalysts())
            out.add(new Reaction.Catalyst(amount.id(), amount.grams(), amount.purity()));
        return out;
    }

    /** {@code reaction} or {@code reaction#channel}: the id the engine uses. */
    public String id()
    {
        return channelId == null ? reactionId : reactionId + "#" + channelId;
    }

    /** {@link #id()} plus a marker for a reverse elementary step. */
    public String displayId()
    {
        return direction == Direction.REVERSE ? id() + "(reverse)" : id();
    }

    public boolean isReverse()
    {
        return direction == Direction.REVERSE;
    }

    public List<String> inputIds()
    {
        List<String> ids = new ArrayList<>(inputs.size());
        for (Reaction.Amount amount : inputs) ids.add(amount.id());
        return List.copyOf(ids);
    }

    public List<String> outputIds()
    {
        List<String> ids = new ArrayList<>(outputs.size());
        for (Reaction.Amount amount : outputs) ids.add(amount.id());
        return List.copyOf(ids);
    }

    public boolean produces(String substanceId)
    {
        for (Reaction.Amount amount : outputs)
            if (amount.id().equals(substanceId)) return true;
        return false;
    }

    public boolean consumes(String substanceId)
    {
        for (Reaction.Amount amount : inputs)
            if (amount.id().equals(substanceId)) return true;
        return false;
    }

    /** Sorted catalyst ids, for display. */
    public List<String> catalystIds()
    {
        Set<String> ids = new LinkedHashSet<>();
        for (Reaction.Catalyst catalyst : catalysts) ids.add(catalyst.id());
        return List.copyOf(ids);
    }

    /** {@code "ethanol 46 g + acetic_acid 60 g"} in English units. */
    public String describeInputs()
    {
        return amounts(inputs);
    }

    /** {@code "ethyl_acetate 88 g"} in English units. */
    public String describeOutputs()
    {
        return amounts(outputs);
    }

    public String describeCatalysts()
    {
        StringBuilder sb = new StringBuilder();
        for (Reaction.Catalyst catalyst : catalysts)
        {
            if (sb.length() > 0) sb.append(", ");
            sb.append(catalyst.id()).append(' ').append(number(catalyst.grams())).append(" g");
        }
        return sb.toString();
    }

    /** {@code "input -> step -> output"} one-liner, indented by the caller. */
    public String flowText()
    {
        return describeInputs() + " -> " + displayId() + " -> " + describeOutputs();
    }

    /** Stable identity used by route deduplication. */
    public String key()
    {
        return id() + (direction == Direction.REVERSE ? "|reverse" : "");
    }

    private static String amounts(List<Reaction.Amount> amounts)
    {
        StringBuilder sb = new StringBuilder();
        for (Reaction.Amount amount : amounts)
        {
            if (sb.length() > 0) sb.append(" + ");
            sb.append(amount.id()).append(' ').append(number(amount.grams())).append(" g");
        }
        return sb.toString();
    }

    private static String number(double value)
    {
        if (value == Math.rint(value) && Math.abs(value) < 1.0e9)
            return Long.toString((long) value);
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
