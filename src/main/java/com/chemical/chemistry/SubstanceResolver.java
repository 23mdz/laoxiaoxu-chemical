package com.chemical.chemistry;

import com.chemical.api.Substance;

import java.util.Locale;
import java.util.Optional;

/**
 * Resolves user text from the formula dispenser into a substance.
 * Accepts, in order: substance id, exact formula, Chinese name, English name,
 * then a case-insensitive substring match over id / names / formula.
 */
public final class SubstanceResolver
{
    private SubstanceResolver()
    {
    }

    public static Optional<Substance> resolve(String input)
    {
        if (input == null) return Optional.empty();
        String raw = input.trim();
        if (raw.isEmpty()) return Optional.empty();

        // 1. exact id
        Optional<Substance> byId = SubstanceManager.get(raw.toLowerCase(Locale.ROOT));
        if (byId.isPresent()) return byId;

        // 2. exact formula
        Optional<Substance> byFormula = SubstanceManager.byFormula(raw);
        if (byFormula.isPresent()) return byFormula;

        // 3. exact display name
        for (Substance s : SubstanceManager.all())
        {
            if (s.nameZh().equals(raw) || s.nameEn().equalsIgnoreCase(raw))
                return Optional.of(s);
        }

        // 4. substring search over names, id and formula
        String needle = raw.toLowerCase(Locale.ROOT);
        for (Substance s : SubstanceManager.sorted())
        {
            if (s.id().contains(needle)
                    || s.formula().toLowerCase(Locale.ROOT).contains(needle)
                    || s.nameEn().toLowerCase(Locale.ROOT).contains(needle)
                    || s.nameZh().contains(raw))
                return Optional.of(s);
        }
        return Optional.empty();
    }
}
