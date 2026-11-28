package com.chemical.content;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.MissingReferences;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.List;

/**
 * Post-load / post-reload reference check: every substance, flag and port type
 * used by a reaction or apparatus must resolve. Problems are reported by
 * {@code /chemistry audit content} and logged after a reload.
 */
public final class ReferenceValidator
{
    private ReferenceValidator()
    {
    }

    public static List<String> validate()
    {
        List<String> problems = new ArrayList<>();

        for (Reaction reaction : com.chemical.reaction.ReactionRegistry.all())
        {
            checkAmounts(problems, reaction.id(), "input", reaction.inputs());
            checkAmounts(problems, reaction.id(), "catalyst", reaction.catalysts());
            checkAmounts(problems, reaction.id(), "output", reaction.outputs());
            checkAmounts(problems, reaction.id(), "side_product", reaction.sideProducts());
        }

        for (var type : ApparatusRegistry.all())
        {
            if (type.portType() == com.chemical.apparatus.PortType.NONE)
                problems.add("apparatus " + type.id() + " has port_type NONE");
            for (String behavior : type.behaviors())
                if (!com.chemical.apparatus.ApparatusBehaviors.known().contains(behavior))
                    problems.add("apparatus " + type.id() + " declares unknown behavior '" + behavior + "'");
        }

        for (var entry : MissingReferences.all().entrySet())
        {
            if (SubstanceManager.get(entry.getKey()).isEmpty())
                problems.add("missing substance '" + entry.getKey() + "' requested "
                        + entry.getValue() + " time(s) at runtime");
        }
        return problems;
    }

    private static void checkAmounts(List<String> problems, String reactionId, String side,
                                     List<Reaction.Amount> amounts)
    {
        for (Reaction.Amount amount : amounts)
            if (SubstanceManager.get(amount.id()).isEmpty())
                problems.add("reaction " + reactionId + " references missing " + side
                        + " substance '" + amount.id() + "'");
    }

    public static boolean isValid()
    {
        return validate().isEmpty();
    }
}
