package com.chemical.neoforge;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi.VleResult;
import com.chemical.core.thermo.impl.AntoineVaporPressureModel;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.TableHeatCapacityModel;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.thermo.impl.ThermoPropertyData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * V20 P4c: pure-Java adapter between the NeoForge data pack and the ported
 * tier-1 thermodynamics ({@code com.chemical.core.thermo}).
 *
 * <p>Nothing here invents a property: a missing species, an out-of-range
 * temperature or a single-phase flash fails explicitly with the reason instead
 * of falling back to a default or extrapolating. The specific-heat table
 * ({@code thermo/builtin.json}, J per gram per kelvin) is converted with the
 * migrated molar masses; rows whose molar mass is unknown stay unconverted and
 * are never guessed. The reactor uses {@link #cpJPerMolK(String, double)} as a
 * temperature-dependent Cp source for its energy balance; when neither the
 * tier-1 property nor the table covers a species the caller keeps the declared
 * constant from the substance table.</p>
 */
public final class NeoThermo
{
    /** Normal pressure used for the reported normal boiling point, Pa. */
    public static final double ATM_PA = 101_325.0;
    private static final double REFERENCE_TEMPERATURE_K = 298.15;

    /**
     * One binary azeotrope row as authored in {@code data/chemical/azeotropes}.
     *
     * @param substance  the non-water partner
     * @param fraction   authored fraction from the table (not re-interpreted)
     * @param boilingC   azeotropic boiling point, degrees Celsius
     * @param source     provenance text (falls back to the file name)
     */
    public record Azeotrope(String substance, double fraction, double boilingC, String source)
    {
        public Azeotrope
        {
            if (substance == null || substance.isBlank())
                throw new IllegalArgumentException("azeotrope substance is required");
            if (!Double.isFinite(fraction) || fraction <= 0.0 || fraction >= 1.0)
                throw new IllegalArgumentException("azeotrope fraction must be inside (0, 1), got " + fraction);
            if (!Double.isFinite(boilingC))
                throw new IllegalArgumentException("azeotrope boiling point must be finite, got " + boilingC);
            if (source == null || source.isBlank()) source = "azeotropes";
        }
    }

    /** Result of a read-only calculation command: success flag plus printable lines. */
    public record Report(boolean ok, List<String> lines)
    {
        public Report
        {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    private final ThermoProperties properties;
    private final AntoineVaporPressureModel vaporPressure;
    private final RaoultVleModel vle;
    private final IdealEnthalpyService enthalpy;
    private final TableHeatCapacityModel heatCapacity;
    private final List<Azeotrope> azeotropes;
    private final Map<String, Double> specificHeatJPerGramK;
    private final Map<String, Double> specificHeatJPerMolK;

    private NeoThermo(ThermoProperties properties, List<Azeotrope> azeotropes,
                      Map<String, Double> specificHeatJPerGramK,
                      Map<String, Double> molarMasses)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
        this.vaporPressure = new AntoineVaporPressureModel(properties);
        this.vle = new RaoultVleModel(properties);
        this.enthalpy = new IdealEnthalpyService(properties);
        this.heatCapacity = new TableHeatCapacityModel(properties);
        this.azeotropes = List.copyOf(azeotropes == null ? List.of() : azeotropes);
        this.specificHeatJPerGramK = Collections.unmodifiableMap(
                new LinkedHashMap<>(specificHeatJPerGramK == null ? Map.of() : specificHeatJPerGramK));
        Map<String, Double> perMole = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : this.specificHeatJPerGramK.entrySet())
        {
            Double mass = molarMasses == null ? null : molarMasses.get(entry.getKey());
            if (mass != null && Double.isFinite(mass) && mass > 0.0)
                perMole.put(entry.getKey(), entry.getValue() * mass);
        }
        this.specificHeatJPerMolK = Collections.unmodifiableMap(perMole);
    }

    /** Empty thermo state used before the data pack loads. */
    public static NeoThermo empty()
    {
        return new NeoThermo(new ThermoProperties(List.of()), List.of(), Map.of(), Map.of());
    }

    /**
     * Builds the adapter from the already parsed property dataset plus the
     * azeotrope and specific-heat JSON roots. Unknown roots mean "no data".
     */
    public static NeoThermo load(ThermoProperties properties, JsonObject azeotropeRoot,
                                 JsonObject specificHeatRoot, Map<String, Double> molarMasses)
    {
        return new NeoThermo(properties == null ? new ThermoProperties(List.of()) : properties,
                parseAzeotropes(azeotropeRoot), parseSpecificHeat(specificHeatRoot), molarMasses);
    }

    /** Parses the {@code azeotropes} array strictly; unknown roots return an empty list. */
    public static List<Azeotrope> parseAzeotropes(JsonObject root)
    {
        if (root == null) return List.of();
        JsonArray array = root.getAsJsonArray("azeotropes");
        if (array == null) throw new IllegalArgumentException("azeotrope file is missing the 'azeotropes' array");
        List<Azeotrope> parsed = new ArrayList<>();
        int index = 0;
        for (JsonElement element : array)
        {
            if (!element.isJsonObject())
                throw new IllegalArgumentException("azeotrope row " + index + " is not an object");
            JsonObject row = element.getAsJsonObject();
            String substance = requiredString(row, "substance", "azeotrope row " + index);
            if (!row.has("fraction") || !row.get("fraction").isJsonPrimitive())
                throw new IllegalArgumentException("azeotrope row " + index + " is missing 'fraction'");
            if (!row.has("boiling_c") || !row.get("boiling_c").isJsonPrimitive())
                throw new IllegalArgumentException("azeotrope row " + index + " is missing 'boiling_c'");
            String source = row.has("source") && row.get("source").isJsonPrimitive()
                    ? row.get("source").getAsString() : "azeotropes/water.json";
            parsed.add(new Azeotrope(substance, row.get("fraction").getAsDouble(),
                    row.get("boiling_c").getAsDouble(), source));
            index++;
        }
        return List.copyOf(parsed);
    }

    /** Parses {@code thermo/builtin.json} (specific heat, J per gram per kelvin). */
    public static Map<String, Double> parseSpecificHeat(JsonObject root)
    {
        if (root == null) return Map.of();
        JsonArray array = root.getAsJsonArray("thermo");
        if (array == null) throw new IllegalArgumentException("thermo table is missing the 'thermo' array");
        Map<String, Double> parsed = new LinkedHashMap<>();
        int index = 0;
        for (JsonElement element : array)
        {
            if (!element.isJsonObject())
                throw new IllegalArgumentException("thermo row " + index + " is not an object");
            JsonObject row = element.getAsJsonObject();
            String substance = requiredString(row, "substance", "thermo row " + index);
            if (!row.has("specific_heat_j_per_g_K") || !row.get("specific_heat_j_per_g_K").isJsonPrimitive())
                throw new IllegalArgumentException("thermo row " + index + " is missing 'specific_heat_j_per_g_K'");
            double value = row.get("specific_heat_j_per_g_K").getAsDouble();
            if (!Double.isFinite(value) || value <= 0.0)
                throw new IllegalArgumentException("thermo row " + index + " has a non-positive heat capacity " + value);
            if (parsed.put(substance, value) != null)
                throw new IllegalArgumentException("duplicate thermo row for " + substance);
            index++;
        }
        return Collections.unmodifiableMap(parsed);
    }

    private static String requiredString(JsonObject row, String field, String where)
    {
        if (!row.has(field) || !row.get(field).isJsonPrimitive()
                || !row.get(field).getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + " is missing string field '" + field + "'");
        String value = row.get(field).getAsString();
        if (value.isBlank()) throw new IllegalArgumentException(where + " has a blank '" + field + "'");
        return value;
    }

    // ------------------------------------------------------------ accessors ----

    public ThermoProperties properties()
    {
        return properties;
    }

    public AntoineVaporPressureModel vaporPressure()
    {
        return vaporPressure;
    }

    public RaoultVleModel vleModel()
    {
        return vle;
    }

    public IdealEnthalpyService enthalpyService()
    {
        return enthalpy;
    }

    public TableHeatCapacityModel heatCapacityModel()
    {
        return heatCapacity;
    }

    public List<Azeotrope> azeotropes()
    {
        return azeotropes;
    }

    public Map<String, Double> specificHeatJPerGramK()
    {
        return specificHeatJPerGramK;
    }

    /** Specific heat converted to J/(mol*K) for rows whose molar mass is known. */
    public Map<String, Double> specificHeatJPerMolK()
    {
        return specificHeatJPerMolK;
    }

    public int propertyCount()
    {
        return properties.size();
    }

    public int specificHeatRowCount()
    {
        return specificHeatJPerGramK.size();
    }

    public boolean isEmpty()
    {
        return properties.isEmpty() && azeotropes.isEmpty() && specificHeatJPerGramK.isEmpty();
    }

    public List<String> propertyIds()
    {
        List<String> ids = new ArrayList<>();
        for (SpeciesId id : properties.ids()) ids.add(id.value());
        Collections.sort(ids);
        return List.copyOf(ids);
    }

    public List<String> specificHeatIds()
    {
        List<String> ids = new ArrayList<>(specificHeatJPerGramK.keySet());
        Collections.sort(ids);
        return List.copyOf(ids);
    }

    public boolean hasProperty(String substance)
    {
        if (substance == null || substance.isBlank()) return false;
        return properties.find(new SpeciesId(substance)).isPresent();
    }

    /** List of azeotrope substance names, for command suggestions. */
    public List<String> azeotropeSubstances()
    {
        List<String> ids = new ArrayList<>();
        for (Azeotrope azeotrope : azeotropes) ids.add(azeotrope.substance());
        return List.copyOf(ids);
    }

    // ------------------------------------------------------------- lookups ----

    /** Antoine saturation pressure in Pa; empty for unknown/out-of-range input. */
    public OptionalDouble saturationPressurePa(String substance, double temperatureK)
    {
        if (substance == null || substance.isBlank()) return OptionalDouble.empty();
        return vaporPressure.saturationPressurePa(new SpeciesId(substance), temperatureK);
    }

    /**
     * Cp in J/(mol*K) at T: the tier-1 property when it covers T, else the
     * generic specific-heat table converted with the migrated molar mass.
     * Returns {@code NaN} when neither source covers the species (never 0, so
     * the reactor keeps its declared constant instead of losing all heat
     * capacity).
     */
    public double cpJPerMolK(String substance, double temperatureK)
    {
        if (substance == null || substance.isBlank()
                || !Double.isFinite(temperatureK) || temperatureK <= 0.0)
            return Double.NaN;
        Optional<ThermoPropertyData> data = properties.find(new SpeciesId(substance));
        if (data.isPresent() && data.get().liquidHeatCapacity().covers(temperatureK))
            return data.get().liquidHeatCapacity().cpJPerMolK(temperatureK);
        Double table = specificHeatJPerMolK.get(substance);
        return table != null && Double.isFinite(table) && table > 0.0 ? table : Double.NaN;
    }

    /** Human-readable origin of {@link #cpJPerMolK(String, double)}, or "none". */
    public String cpSource(String substance, double temperatureK)
    {
        if (substance == null || substance.isBlank()
                || !Double.isFinite(temperatureK) || temperatureK <= 0.0)
            return "none";
        Optional<ThermoPropertyData> data = properties.find(new SpeciesId(substance));
        if (data.isPresent() && data.get().liquidHeatCapacity().covers(temperatureK))
            return "tier1 properties";
        if (specificHeatJPerMolK.containsKey(substance))
            return "thermo/builtin.json specific heat x molar mass";
        return "none";
    }

    /** Latent heat J/mol at T; empty when the substance has no vaporisation table covering T. */
    public OptionalDouble latentHeatJPerMol(String substance, double temperatureK)
    {
        if (substance == null || substance.isBlank()
                || !Double.isFinite(temperatureK) || temperatureK <= 0.0)
            return OptionalDouble.empty();
        Optional<ThermoPropertyData> data = properties.find(new SpeciesId(substance));
        if (data.isEmpty() || !data.get().vaporization().covers(temperatureK))
            return OptionalDouble.empty();
        return OptionalDouble.of(data.get().vaporization().latentHeatJPerMol(temperatureK));
    }

    /** Liquid sensible enthalpy (298.15 K -> T) J/mol; throws when Cp/range is missing. */
    public double liquidSensibleEnthalpyJPerMol(String substance, double temperatureK)
    {
        ThermoPropertyData data = properties.require(new SpeciesId(substance));
        return enthalpy.liquidSensibleEnthalpyJPerMol(data, temperatureK);
    }

    // ------------------------------------------------------------ commands ----

    /**
     * Read-only {@code /chemical neo vle <substance> <T>} report: Antoine
     * saturation pressure, normal boiling point, Cp, sensible enthalpy, latent
     * heat, formation enthalpy and any matching azeotrope.
     */
    public Report vleReport(String substance, double temperatureK)
    {
        String id = substance == null ? "" : substance.trim();
        if (id.isEmpty()) return new Report(false, List.of("substance is required"));
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            return new Report(false, List.of(String.format(Locale.ROOT,
                    "temperature must be finite and > 0 K, got %s", temperatureK)));
        Optional<ThermoPropertyData> found = properties.find(new SpeciesId(id));
        if (found.isEmpty())
            return new Report(false, List.of("no tier-1 thermo data for '" + id + "' (available: "
                    + String.join(", ", propertyIds()) + "); refusing to guess"));
        ThermoPropertyData data = found.get();

        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "vle %s at T=%.4f K:", id, temperatureK));
        double psat;
        try
        {
            psat = vaporPressure.requireSaturationPressurePa(new SpeciesId(id), temperatureK);
        }
        catch (MissingThermoDataException e)
        {
            return new Report(false, List.of("vle " + id + " unavailable: " + e.getMessage()));
        }
        lines.add(String.format(Locale.ROOT,
                "  Psat=%.3f Pa (%.6f bar) | Antoine A=%.5f B=%.3f C=%.3f | valid %s%s",
                psat, psat / 1.0e5, data.antoine().a(), data.antoine().b(), data.antoine().c(),
                data.antoine().validityRange(), data.antoine().estimate() ? " [ESTIMATED]" : ""));
        try
        {
            VleResult boil = vle.bubblePoint(Map.of(new SpeciesId(id), 1.0), ATM_PA);
            lines.add(String.format(Locale.ROOT,
                    "  normal boiling point at %.0f Pa: %.4f K (%.3f C)", ATM_PA,
                    boil.temperatureK(), boil.temperatureK() - 273.15));
        }
        catch (RuntimeException e)
        {
            lines.add("  normal boiling point at " + String.format(Locale.ROOT, "%.0f", ATM_PA)
                    + " Pa unavailable: " + e.getMessage());
        }

        double cp = cpJPerMolK(id, temperatureK);
        boolean tier1Cp = data.liquidHeatCapacity().covers(temperatureK);
        if (Double.isFinite(cp))
            lines.add(String.format(Locale.ROOT, "  Cp(l)=%.4f J/(mol*K) | source=%s%s",
                    cp, cpSource(id, temperatureK),
                    tier1Cp && data.liquidHeatCapacity().estimate() ? " [ESTIMATED]" : ""));
        else
            lines.add("  Cp(l) unavailable at this temperature (no declared data in range)");
        try
        {
            double sensible = enthalpy.liquidSensibleEnthalpyJPerMol(data, temperatureK);
            lines.add(String.format(Locale.ROOT,
                    "  H_liq(T)-H_liq(%.2f K)=%.3f J/mol (integrated Cp)%s", REFERENCE_TEMPERATURE_K, sensible,
                    data.liquidHeatCapacity().estimate() ? " [ESTIMATED]" : ""));
        }
        catch (MissingThermoDataException e)
        {
            lines.add("  sensible enthalpy unavailable: " + e.getMessage());
        }
        OptionalDouble latent = latentHeatJPerMol(id, temperatureK);
        if (latent.isPresent())
            lines.add(String.format(Locale.ROOT, "  latent heat (liquid->gas)=%.3f J/mol (%.1f C)%s",
                    latent.getAsDouble(), temperatureK - 273.15,
                    data.vaporization().estimate() ? " [ESTIMATED]" : ""));
        else
            lines.add("  latent heat unavailable at this temperature (no vaporisation anchors covering T)");
        lines.add(String.format(Locale.ROOT, "  Hf_liq(298.15 K)=%.3f J/mol%s", data.formation().deltaHJPerMol(),
                data.formation().estimate() ? " [ESTIMATED]" : ""));
        for (Azeotrope azeotrope : azeotropes)
            if (azeotrope.substance().equals(id))
                lines.add(String.format(Locale.ROOT,
                        "  azeotrope with water: fraction=%.3f boiling=%.1f C (source: %s)",
                        azeotrope.fraction(), azeotrope.boilingC(), azeotrope.source()));
        return new Report(true, lines);
    }

    /**
     * Read-only binary Raoult VLE at fixed T: bubble/dew pressures, bubble
     * temperature at 1 atm and, when the state is two-phase, the isothermal
     * flash split. Uses the ported {@link RaoultVleModel}.
     */
    public Report binaryVleReport(String first, String second, double temperatureK)
    {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty() || b.isEmpty()) return new Report(false, List.of("two substances are required"));
        if (a.equals(b)) return new Report(false, List.of("two different substances are required, got " + a));
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            return new Report(false, List.of(String.format(Locale.ROOT,
                    "temperature must be finite and > 0 K, got %s", temperatureK)));
        List<String> missing = new ArrayList<>();
        if (!hasProperty(a)) missing.add(a);
        if (!hasProperty(b)) missing.add(b);
        if (!missing.isEmpty())
            return new Report(false, List.of("no tier-1 thermo data for " + String.join(", ", missing)
                    + " (available: " + String.join(", ", propertyIds()) + "); refusing to guess"));

        double psatA;
        double psatB;
        try
        {
            psatA = vaporPressure.requireSaturationPressurePa(new SpeciesId(a), temperatureK);
            psatB = vaporPressure.requireSaturationPressurePa(new SpeciesId(b), temperatureK);
        }
        catch (MissingThermoDataException e)
        {
            return new Report(false, List.of("binary VLE unavailable: " + e.getMessage()));
        }

        Map<SpeciesId, Double> equimolar = new LinkedHashMap<>();
        equimolar.put(new SpeciesId(a), 0.5);
        equimolar.put(new SpeciesId(b), 0.5);

        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "binary VLE %s/%s at T=%.4f K:", a, b, temperatureK));
        double bubblePressure = 0.5 * psatA + 0.5 * psatB;
        lines.add(String.format(Locale.ROOT,
                "  at T: bubble pressure=%.3f Pa, y_%s=%.6f, y_%s=%.6f (Raoult, x=0.5/0.5)",
                bubblePressure, a, 0.5 * psatA / bubblePressure, b, 0.5 * psatB / bubblePressure));
        double dewPressure = 1.0 / (0.5 / psatA + 0.5 / psatB);
        lines.add(String.format(Locale.ROOT,
                "  at T: dew pressure=%.3f Pa, x_%s=%.6f, x_%s=%.6f (Raoult, y=0.5/0.5)",
                dewPressure, a, 0.5 * dewPressure / psatA, b, 0.5 * dewPressure / psatB));
        try
        {
            VleResult bubble = vle.bubblePoint(equimolar, ATM_PA);
            lines.add(String.format(Locale.ROOT,
                    "  bubble point at %.0f Pa: T=%.4f K, y_%s=%.6f, y_%s=%.6f",
                    ATM_PA, bubble.temperatureK(), a,
                    bubble.vapourMoleFractions().getOrDefault(new SpeciesId(a), Double.NaN), b,
                    bubble.vapourMoleFractions().getOrDefault(new SpeciesId(b), Double.NaN)));
        }
        catch (RuntimeException e)
        {
            lines.add("  bubble point at 101325 Pa unavailable: " + e.getMessage());
        }
        try
        {
            RaoultVleModel.Flash flash = vle.flashWithFraction(equimolar, temperatureK, ATM_PA);
            lines.add(String.format(Locale.ROOT,
                    "  isothermal flash at 101325 Pa: vapour fraction=%.6f, x_%s=%.6f, y_%s=%.6f",
                    flash.vaporFraction(), a,
                    flash.result().liquidMoleFractions().getOrDefault(new SpeciesId(a), Double.NaN), a,
                    flash.result().vapourMoleFractions().getOrDefault(new SpeciesId(a), Double.NaN)));
        }
        catch (RuntimeException e)
        {
            lines.add("  isothermal flash at 101325 Pa: " + e.getMessage());
        }
        return new Report(true, lines);
    }

    /** One-line counts plus the loaded species, for {@code /chemical neo thermo}. */
    public List<String> summaryLines()
    {
        List<String> lines = new ArrayList<>();
        lines.add("thermo: species=" + properties.size() + " azeotropes=" + azeotropes.size()
                + " specific_heat_rows=" + specificHeatJPerGramK.size()
                + " specific_heat_molar_rows=" + specificHeatJPerMolK.size());
        lines.add("thermo species: " + String.join(", ", propertyIds()));
        lines.add("thermo azeotrope partners: " + String.join(", ", azeotropeSubstances()));
        return List.copyOf(lines);
    }
}
