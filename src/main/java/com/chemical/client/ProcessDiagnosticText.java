package com.chemical.client;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * UX-017: player-facing text for the local diagnostics of a process device.
 *
 * <p>The process panel receives raw diagnostic lines from the block entity
 * ({@code CODE: message}, {@code warning: ...} and the NBT load diagnostics
 * {@code nbt_invalid:setting:key} / {@code nbt_clamped:setting:key}). The
 * basic tier shows a short reason plus the next step, grouped by category so
 * the language files only need one reason/next pair per category. The advanced
 * tier keeps the complete original line for debugging.</p>
 *
 * <p>Only local, device-level causes are described: the text never guesses an
 * upstream root cause. An unknown code falls back to
 * {@code chemical.process.diagnostic.local.reason} with the original code as
 * its argument, so no diagnostic can crash or disappear silently.</p>
 */
public final class ProcessDiagnosticText
{
    /** Prefix of the new {@code chemical.process.*} language keys. */
    public static final String KEY_PREFIX = "chemical.process.diagnostic.";
    /** Category of codes without a known reason/next pair. */
    public static final String LOCAL = "local";

    /**
     * Known local diagnostic codes -> category. Codes are part of the debug
     * contract of the unit operations, the flowsheet planner/runner and the NBT
     * load path; see {@code UnitOpDiagnostics}, {@code PfrDiagnostics},
     * {@code SeparationDiagnostics}, {@code DistillationDiagnostics},
     * {@code FlowPlanner}, {@code FlowsheetRun} and {@code WorldFlowDevice}.
     */
    private static final Map<String, String> CATEGORIES = Map.ofEntries(
            // no feed / no flow into this device
            Map.entry("NO_FLOW", "no_feed"),
            Map.entry("PFR_NO_FLOW", "no_feed"),
            Map.entry("HX_NO_FLOW", "no_feed"),
            Map.entry("FLASH_NO_FEED", "no_feed"),
            Map.entry("DIST_NO_FEED", "no_feed"),
            Map.entry("SEP_EXTRACTOR_NO_FEED", "no_feed"),
            Map.entry("SEP_CRYSTALLIZER_NO_FEED", "no_feed"),
            Map.entry("SEP_DRYER_NO_FEED", "no_feed"),
            Map.entry("SEP_EXTRACTOR_NO_SOLVENT", "no_feed"),
            Map.entry("MISSING_INPUT", "no_feed"),
            Map.entry("MISSING_INPUT_STREAM", "no_feed"),
            // pump / hydraulic limits
            Map.entry("INSUFFICIENT_HEAD", "pump_limit"),
            Map.entry("FLOW_THROTTLED", "pump_limit"),
            Map.entry("PUMP_DRY_RUN", "pump_limit"),
            Map.entry("PUMP_OVERPRESSURE", "pump_limit"),
            // full outlet / receiving tank
            Map.entry("OUTLET_CAPACITY_FULL", "outlet_full"),
            Map.entry("TANK_OVERFLOW", "outlet_full"),
            Map.entry("CAPACITY_EXCEEDED", "outlet_full"),
            Map.entry("COMMIT_OVERFLOW", "outlet_full"),
            // missing liquid inventory
            Map.entry("TANK_INSUFFICIENT_HOLDUP", "holdup"),
            Map.entry("CSTR_NO_HOLDUP", "holdup"),
            Map.entry("PFR_NO_HOLDUP", "holdup"),
            // missing port / container
            Map.entry("MISSING_OUTPUT_STREAM", "connection"),
            Map.entry("NO_CONTAINER", "connection"),
            Map.entry("SEP_EXTRACTOR_NO_OUTLET", "connection"),
            // invalid or unsupported settings
            Map.entry("INVALID_PARAMETER", "invalid_setting"),
            Map.entry("NON_FINITE_INPUT", "invalid_setting"),
            Map.entry("DEVICE_ID_MISMATCH", "invalid_setting"),
            Map.entry("INVALID_SPLIT_FRACTION", "invalid_setting"),
            Map.entry("SPLIT_NOT_CONSERVED", "invalid_setting"),
            Map.entry("BAD_DT", "invalid_setting"),
            Map.entry("PFR_INVALID_SEGMENT_COUNT", "invalid_setting"),
            Map.entry("PFR_INCONSISTENT_PARAMETERS", "invalid_setting"),
            Map.entry("PFR_RESIDENCE_TIME_OUT_OF_RANGE", "invalid_setting"),
            Map.entry("PFR_UNSUPPORTED_PHASE", "invalid_setting"),
            Map.entry("PFR_SPECIES_LIMIT", "invalid_setting"),
            Map.entry("CSTR_UNSUPPORTED_PHASE", "invalid_setting"),
            Map.entry("DIST_INVALID_INPUT", "invalid_setting"),
            Map.entry("DIST_UNSUPPORTED_MODE", "invalid_setting"),
            Map.entry("DIST_OVERSPECIFIED", "invalid_setting"),
            Map.entry("SEP_INVALID_PARAMETER", "invalid_setting"),
            Map.entry("SEP_EXTRACTOR_INVALID_STAGE_COUNT", "invalid_setting"),
            // model data / operating point the calculation cannot solve
            Map.entry("THERMO_UNAVAILABLE", "model_data"),
            Map.entry("TEMPERATURE_NOT_BRACKETED", "model_data"),
            Map.entry("HX_TEMPERATURE_CROSS", "model_data"),
            Map.entry("HX_NOT_CONVERGED", "model_data"),
            Map.entry("CSTR_REACTION_FAILURE", "model_data"),
            Map.entry("CSTR_STEP_TOO_LARGE", "model_data"),
            Map.entry("CSTR_NEGATIVE_HOLDUP", "model_data"),
            Map.entry("CSTR_NON_FINITE_HOLDUP", "model_data"),
            Map.entry("CSTR_INVALID_TEMPERATURE", "model_data"),
            Map.entry("CSTR_INVALID_HEAT_CAPACITY", "model_data"),
            Map.entry("FLASH_SINGLE_PHASE", "model_data"),
            Map.entry("FLASH_NOT_AVAILABLE", "model_data"),
            Map.entry("FLASH_INVALID_SPLIT", "model_data"),
            Map.entry("FLASH_MATERIAL_BALANCE_FAILED", "model_data"),
            Map.entry("PFR_REACTION_FAILURE", "model_data"),
            Map.entry("PFR_NOT_CONVERGED", "model_data"),
            Map.entry("PFR_TEMPERATURE_OUT_OF_RANGE", "model_data"),
            Map.entry("PFR_NON_FINITE_STATE", "model_data"),
            Map.entry("PFR_THERMO_UNAVAILABLE", "model_data"),
            Map.entry("DIST_VLE_UNAVAILABLE", "model_data"),
            Map.entry("DIST_TEMPERATURE_OUT_OF_RANGE", "model_data"),
            Map.entry("DIST_NEGATIVE_FLOW", "model_data"),
            Map.entry("DIST_DRY_STAGE", "model_data"),
            Map.entry("DIST_NO_VAPOR_FLOW", "model_data"),
            Map.entry("DIST_PROFILE_INVALID", "model_data"),
            Map.entry("DIST_SINGULAR_MATRIX", "model_data"),
            Map.entry("DIST_MATERIAL_CLOSURE_FAILED", "model_data"),
            Map.entry("DIST_ENERGY_CLOSURE_FAILED", "model_data"),
            Map.entry("DIST_ENTHALPY_UNAVAILABLE", "model_data"),
            Map.entry("DIST_COMPOSITION_EXTRAPOLATION", "model_data"),
            Map.entry("DIST_NOT_CONVERGED", "model_data"),
            Map.entry("DIST_AZEOTROPE_LIMIT", "model_data"),
            Map.entry("SEP_EXTRACTOR_LLE_UNAVAILABLE", "model_data"),
            Map.entry("SEP_CRYSTALLIZER_NOT_AVAILABLE", "model_data"),
            Map.entry("SEP_CRYSTALLIZER_INFEASIBLE", "model_data"),
            Map.entry("SEP_EXTRACTOR_MATERIAL_BALANCE_FAILED", "model_data"),
            Map.entry("SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED", "model_data"),
            Map.entry("SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE", "model_data"),
            Map.entry("SEP_DRYER_DATA_UNAVAILABLE", "model_data"),
            Map.entry("SEP_DRYER_INVALID_RESULT", "model_data"),
            Map.entry("SEP_DRYER_MATERIAL_BALANCE_FAILED", "model_data"),
            // extraction setup against the current feed
            Map.entry("SEP_EXTRACTOR_NO_CARRIER", "separator_setup"),
            Map.entry("SEP_EXTRACTOR_NO_SOLUTE", "separator_setup"),
            Map.entry("SEP_EXTRACTOR_SOLUTE_ABSENT", "separator_setup"),
            Map.entry("SEP_EXTRACTOR_NO_SOLUTE_DATA", "separator_setup"),
            // NBT load diagnostics (repaired settings)
            Map.entry("NBT_INVALID", "load"),
            Map.entry("NBT_CLAMPED", "load"),
            Map.entry("NBT_TOO_LONG", "load"));

    private ProcessDiagnosticText()
    {
    }

    /**
     * Extracts the diagnostic code from one raw line. {@code CODE: message}
     * uses the text before the first colon; {@code warning: CODE ...} uses the
     * first token after the prefix when it looks like a code. Lines without a
     * code (for example a free-text warning) keep their first token or
     * {@code warning} so the fallback still names something. Never throws.
     */
    public static String codeOf(String line)
    {
        if (line == null) return "";
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return "";
        boolean warning = trimmed.regionMatches(true, 0, "warning:", 0, 8);
        String body = warning ? trimmed.substring(8).trim() : trimmed;
        if (body.isEmpty()) return warning ? "warning" : "";
        int colon = body.indexOf(':');
        if (colon > 0)
        {
            String head = body.substring(0, colon).trim();
            if (looksLikeCode(head)) return head;
        }
        String first = firstToken(body);
        if (looksLikeCode(first)) return first;
        return warning ? "warning" : first;
    }

    /** Category of a raw diagnostic line ({@link #LOCAL} when unknown). */
    public static String categoryOf(String line)
    {
        String code = codeOf(line);
        if (code.isEmpty()) return LOCAL;
        String category = CATEGORIES.get(code.toUpperCase(Locale.ROOT));
        return category == null ? LOCAL : category;
    }

    /** Translation key of the reason (basic tier) for one raw line. */
    public static String reasonKey(String line)
    {
        return KEY_PREFIX + categoryOf(line) + ".reason";
    }

    /** Translation key of the next step (basic tier) for one raw line. */
    public static String nextKey(String line)
    {
        return KEY_PREFIX + categoryOf(line) + ".next";
    }

    /** Localized reason; the fallback carries the original code as its argument. */
    public static Component reason(String line)
    {
        String code = codeOf(line);
        if (LOCAL.equals(categoryOf(line))) return Component.translatable(reasonKey(line), code);
        return Component.translatable(reasonKey(line));
    }

    /** Localized next step of one raw diagnostic line. */
    public static Component next(String line)
    {
        return Component.translatable(nextKey(line));
    }

    /**
     * Basic tier: up to {@code maxEntries} non-blank diagnostics, each as a
     * reason followed by its next step (two components per entry). Null or
     * blank lines are skipped; a non-positive limit or null list yields an
     * empty list.
     */
    public static List<Component> basicLines(List<String> diagnostics, int maxEntries)
    {
        if (diagnostics == null || diagnostics.isEmpty() || maxEntries <= 0) return List.of();
        List<Component> lines = new ArrayList<>(Math.min(diagnostics.size(), maxEntries) * 2);
        int shown = 0;
        for (String diagnostic : diagnostics)
        {
            if (shown >= maxEntries) break;
            if (diagnostic == null || diagnostic.isBlank()) continue;
            lines.add(reason(diagnostic));
            lines.add(next(diagnostic));
            shown++;
        }
        return List.copyOf(lines);
    }

    /**
     * Advanced tier: up to {@code maxEntries} non-blank diagnostics as their
     * complete original technical line, exactly as stored by the block entity.
     */
    public static List<Component> advancedLines(List<String> diagnostics, int maxEntries)
    {
        if (diagnostics == null || diagnostics.isEmpty() || maxEntries <= 0) return List.of();
        List<Component> lines = new ArrayList<>(Math.min(diagnostics.size(), maxEntries));
        int shown = 0;
        for (String diagnostic : diagnostics)
        {
            if (shown >= maxEntries) break;
            if (diagnostic == null || diagnostic.isBlank()) continue;
            lines.add(Component.literal(diagnostic));
            shown++;
        }
        return List.copyOf(lines);
    }

    /** True for an uppercase code token or a lowercase underscore id (nbt_*). */
    private static boolean looksLikeCode(String token)
    {
        if (token == null || token.isEmpty()) return false;
        if (!token.matches("[A-Za-z][A-Za-z0-9_]*")) return false;
        if (token.indexOf('_') >= 0) return true;
        return token.equals(token.toUpperCase(Locale.ROOT));
    }

    private static String firstToken(String text)
    {
        for (int index = 0; index < text.length(); index++)
        {
            if (Character.isWhitespace(text.charAt(index))) return text.substring(0, index);
        }
        return text;
    }
}
