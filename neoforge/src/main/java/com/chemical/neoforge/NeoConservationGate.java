package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.chemistry.FormulaParser;
import com.chemical.core.species.impl.ConservationValidator;
import com.chemical.core.species.impl.ConservationValidator.Component;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.core.species.impl.ConservationValidator.Violation;
import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * V20 P4b: the 1.20.1 element/mass/charge conservation gate
 * ({@code DataSpeciesCatalog.checkReaction} + {@link ConservationValidator}),
 * ported to the pure-Java NeoForge data path.
 *
 * <p>The copied {@link FormulaParser} resolves formulas and
 * {@link NeoSubstanceTable} supplies the molar mass, element composition and
 * formal charge (summed from {@code structure.atoms[].formal_charge}, exactly
 * like the 1.20.1 {@code SpeciesExtras.totalFormalCharge}). The 1.20.1 default
 * tolerance is 2 % for mass and each element and an exact charge balance. On
 * top of that the NeoForge data set is checked against its declared precision:
 * an absolute mass drift above {@link #DEFAULT_MASS_PRECISION_GRAMS} (0.5 g,
 * the 0.1 g gram columns and their rounding) is rejected even when the 2 %
 * relative tolerance would accept it. This is what flags the 1.4 g
 * {@code fat_saponification} row, which the unchanged 1.20.1 gate accepts
 * (see {@link #audit1_20_1}).
 *
 * <p>Only {@code op == none} primary kinetic steps with a non-empty output
 * side and channel steps with a non-empty output side are checked; the two
 * pure-consumption pseudo reactions ({@code evaporate_water},
 * {@code dry_contents}) have no output side and are reported as exemptions.
 * Unit operations are not kinetic steps and are not part of the 155-step
 * count.</p>
 */
public final class NeoConservationGate
{
    /** 1.20.1 {@link ConservationValidator#DEFAULT_RELATIVE_TOLERANCE} (2 %). */
    public static final double DEFAULT_RELATIVE_TOLERANCE = ConservationValidator.DEFAULT_RELATIVE_TOLERANCE;
    /** NeoForge data precision for declared gram amounts. */
    public static final double DEFAULT_MASS_PRECISION_GRAMS = 0.5;
    /** Disables the extra absolute mass check (pure 1.20.1 behaviour). */
    public static final double NO_MASS_PRECISION_LIMIT = Double.POSITIVE_INFINITY;

    private NeoConservationGate()
    {
    }

    /** Outcome of checking one primary step or channel. */
    public record StepResult(String stepId, String reactionId, boolean exempt,
                             List<Violation> violations, double massDeltaGrams)
    {
        public StepResult
        {
            if (stepId == null || stepId.isBlank()) throw new IllegalArgumentException("step id");
            if (reactionId == null || reactionId.isBlank()) throw new IllegalArgumentException("reaction id");
            violations = violations == null ? List.of() : List.copyOf(violations);
            if (!Double.isFinite(massDeltaGrams) || massDeltaGrams < 0) massDeltaGrams = 0.0;
        }

        public boolean checked()
        {
            return !exempt;
        }

        public boolean conserved()
        {
            return violations.isEmpty();
        }

        public boolean rejected()
        {
            return checked() && !violations.isEmpty();
        }

        public String summary()
        {
            if (exempt) return "exempt (no output side)";
            if (violations.isEmpty()) return "conserved";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < violations.size(); i++)
            {
                if (i > 0) sb.append("; ");
                sb.append(violations.get(i));
            }
            return sb.toString();
        }
    }

    /** Full audit of every kinetic primary step and channel of the reaction table. */
    public record Audit(int reactionCount, int stepCount, int checkedCount, int exemptCount,
                        int rejectedCount, List<StepResult> steps)
    {
        public Audit
        {
            if (reactionCount < 0 || stepCount < 0 || checkedCount < 0 || exemptCount < 0
                    || rejectedCount < 0) throw new IllegalArgumentException("negative audit count");
            steps = steps == null ? List.of() : List.copyOf(steps);
        }

        public List<StepResult> rejectedSteps()
        {
            List<StepResult> out = new ArrayList<>();
            for (StepResult step : steps) if (step.rejected()) out.add(step);
            return out;
        }

        public Set<String> rejectedStepIds()
        {
            Set<String> out = new LinkedHashSet<>();
            for (StepResult step : steps) if (step.rejected()) out.add(step.stepId());
            return out;
        }

        public Set<String> rejectedReactionIds()
        {
            Set<String> out = new LinkedHashSet<>();
            for (StepResult step : steps) if (step.rejected()) out.add(step.reactionId());
            return out;
        }

        public StepResult step(String stepId)
        {
            for (StepResult step : steps) if (step.stepId().equals(stepId)) return step;
            return null;
        }

        public String summary()
        {
            return "reactions=" + reactionCount + " steps=" + stepCount + " checked=" + checkedCount
                    + " exempt=" + exemptCount + " rejected=" + rejectedCount;
        }
    }

    /** NeoForge gate: 1.20.1 relative tolerance plus the declared mass precision check. */
    public static Audit audit(List<Reaction> reactions, NeoSubstanceTable table)
    {
        return audit(reactions, table, DEFAULT_RELATIVE_TOLERANCE, DEFAULT_MASS_PRECISION_GRAMS);
    }

    /** Pure 1.20.1 gate (2 % relative tolerance, no extra absolute mass check). */
    public static Audit audit1_20_1(List<Reaction> reactions, NeoSubstanceTable table)
    {
        return audit(reactions, table, DEFAULT_RELATIVE_TOLERANCE, NO_MASS_PRECISION_LIMIT);
    }

    public static Audit audit(List<Reaction> reactions, NeoSubstanceTable table,
                              double relativeTolerance, double massPrecisionGrams)
    {
        if (reactions == null) throw new IllegalArgumentException("reactions must not be null");
        if (table == null) throw new IllegalArgumentException("substance table must not be null");
        List<StepResult> steps = new ArrayList<>();
        for (Reaction reaction : reactions)
        {
            if (reaction == null) continue;
            if (reaction.kinetics() != null)
                steps.add(checkStep(reaction.id(), reaction.id(), reaction.inputs(), reaction.outputs(),
                        table, relativeTolerance, massPrecisionGrams));
            for (Reaction.Channel channel : reaction.channels())
                steps.add(checkStep(reaction.id() + "#" + channel.id(), reaction.id(), channel.inputs(),
                        channel.outputs(), table, relativeTolerance, massPrecisionGrams));
        }
        int checked = 0;
        int exempt = 0;
        int rejected = 0;
        for (StepResult step : steps)
        {
            if (step.exempt()) exempt++;
            else checked++;
            if (step.rejected()) rejected++;
        }
        return new Audit(reactions.size(), steps.size(), checked, exempt, rejected, steps);
    }

    /** NeoForge gate for one reaction or channel (inputs/outputs in grams). */
    public static Report check(List<Reaction.Amount> inputs, List<Reaction.Amount> outputs,
                               NeoSubstanceTable table)
    {
        return check(inputs, outputs, table, DEFAULT_RELATIVE_TOLERANCE, DEFAULT_MASS_PRECISION_GRAMS);
    }

    /** Pure 1.20.1 gate for one reaction or channel. */
    public static Report check1_20_1(List<Reaction.Amount> inputs, List<Reaction.Amount> outputs,
                                     NeoSubstanceTable table)
    {
        return check(inputs, outputs, table, DEFAULT_RELATIVE_TOLERANCE, NO_MASS_PRECISION_LIMIT);
    }

    public static Report check(List<Reaction.Amount> inputs, List<Reaction.Amount> outputs,
                               NeoSubstanceTable table, double relativeTolerance,
                               double massPrecisionGrams)
    {
        return checked(inputs, outputs, table, relativeTolerance, massPrecisionGrams).report();
    }

    private static StepResult checkStep(String stepId, String reactionId, List<Reaction.Amount> inputs,
                                        List<Reaction.Amount> outputs, NeoSubstanceTable table,
                                        double relativeTolerance, double massPrecisionGrams)
    {
        if (outputs == null || outputs.isEmpty())
            return new StepResult(stepId, reactionId, true, List.of(), 0.0);
        Checked checked = checked(inputs, outputs, table, relativeTolerance, massPrecisionGrams);
        return new StepResult(stepId, reactionId, false, checked.report().violations(),
                checked.massDeltaGrams());
    }

    private record Checked(Report report, double massDeltaGrams)
    {
    }

    private static Checked checked(List<Reaction.Amount> inputs, List<Reaction.Amount> outputs,
                                   NeoSubstanceTable table, double relativeTolerance,
                                   double massPrecisionGrams)
    {
        if (table == null) throw new IllegalArgumentException("substance table must not be null");
        if (Double.isNaN(massPrecisionGrams) || massPrecisionGrams < 0.0)
            throw new IllegalArgumentException("mass precision must be >= 0");
        List<Violation> violations = new ArrayList<>();
        List<Component> left = resolve(inputs, table, violations, "reactant");
        List<Component> right = resolve(outputs, table, violations, "product");
        violations.addAll(ConservationValidator.check(left, right, relativeTolerance).violations());

        double leftMass = 0.0;
        double rightMass = 0.0;
        for (Component component : left) leftMass += component.moles() * component.molarMass();
        for (Component component : right) rightMass += component.moles() * component.molarMass();
        double delta = Math.abs(leftMass - rightMass);
        if (Double.isFinite(massPrecisionGrams) && delta > massPrecisionGrams + 1e-9)
        {
            violations.add(new Violation(Kind.MASS, String.format(Locale.ROOT,
                    "declared mass drift: reactants %.6f g, products %.6f g, |delta| %.6f g exceeds %.3f g precision",
                    leftMass, rightMass, delta, massPrecisionGrams)));
        }
        return new Checked(new Report(violations), delta);
    }

    private static List<Component> resolve(List<Reaction.Amount> amounts, NeoSubstanceTable table,
                                           List<Violation> violations, String side)
    {
        List<Component> components = new ArrayList<>();
        if (amounts == null) return components;
        for (Reaction.Amount amount : amounts)
        {
            if (amount == null)
            {
                violations.add(new Violation(Kind.INVALID_AMOUNT, "null " + side + " amount"));
                continue;
            }
            if (amount.id() == null || amount.id().isBlank())
            {
                violations.add(new Violation(Kind.INVALID_AMOUNT, "blank " + side + " species id"));
                continue;
            }
            if (!Double.isFinite(amount.grams()) || amount.grams() < 0.0)
            {
                violations.add(new Violation(Kind.INVALID_AMOUNT, side + " '" + amount.id()
                        + "' has invalid grams: " + amount.grams()));
                continue;
            }
            Substance substance = table.substance(amount.id());
            if (substance == null)
            {
                violations.add(new Violation(Kind.UNKNOWN_SPECIES, "unknown " + side
                        + " species '" + amount.id() + "'"));
                continue;
            }
            FormulaParser.Composition composition;
            try
            {
                composition = FormulaParser.parse(substance.formula());
            }
            catch (RuntimeException e)
            {
                violations.add(new Violation(Kind.INVALID_FORMULA, "species '" + substance.id()
                        + "' formula '" + substance.formula() + "' cannot be parsed: " + e.getMessage()));
                continue;
            }
            double moles = amount.grams() / substance.molarMass();
            components.add(new Component(substance.id(), substance.formula(), composition.elements(),
                    substance.molarMass(), moles, table.formalCharge(substance.id())));
        }
        return components;
    }
}
