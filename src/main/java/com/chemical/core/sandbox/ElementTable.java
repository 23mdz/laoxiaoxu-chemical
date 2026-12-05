package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Common-element data for the structure sandbox: atomic masses and the valance
 * rules used by {@link ValenceChecker}.
 *
 * <p>Two rule families are used, both intentionally simple and documented as
 * approximate:</p>
 * <ul>
 *   <li>{@link Rule#ELECTRON_COUNT} for main-group non-metals. The number of
 *   non-bonding electrons is {@code valenceElectrons - bondOrderSum - charge};
 *   it must be non-negative and even, and the total bond order must not exceed
 *   {@link Element#maxBonds()} (octet/expanded-octet limit). This accepts
 *   normal molecules, ions such as NH4+, O-, C+ and charge-separated nitro
 *   groups, and rejects neutral tetravalent nitrogen or five-bonded carbon.</li>
 *   <li>{@link Rule#VALENCE_STATES} for metals, where the electron-parity rule
 *   is not meaningful. The allowed bond-order sum is taken from a short table
 *   of common oxidation/valence states; zero bonds with a non-zero formal
 *   charge is accepted as a free ion (e.g. Na+).</li>
 * </ul>
 *
 * <p>This is not a quantum-chemistry model: it is a fast data-quality gate for
 * authored structures. Elements outside the table are reported as
 * {@link Violation.Kind#UNKNOWN_ELEMENT} by the checker instead of being
 * guessed.</p>
 */
public final class ElementTable
{
    public enum Rule
    {
        ELECTRON_COUNT,
        VALENCE_STATES
    }

    public record Element(String symbol,
                          double atomicMass,
                          int valenceElectrons,
                          int maxBonds,
                          Rule rule,
                          Set<Integer> valenceStates)
    {
        public Element
        {
            if (symbol == null || symbol.isBlank()) throw new SandboxException("element symbol must not be blank");
            if (!(atomicMass > 0) || !Double.isFinite(atomicMass))
                throw new SandboxException("atomic mass of " + symbol + " must be positive and finite");
            if (valenceElectrons < 0) throw new SandboxException("valence electrons of " + symbol + " must be >= 0");
            if (maxBonds < 0) throw new SandboxException("max bonds of " + symbol + " must be >= 0");
            if (rule == null) throw new SandboxException("valence rule of " + symbol + " must not be null");
            valenceStates = valenceStates == null ? Set.of() : Set.copyOf(valenceStates);
            if (rule == Rule.VALENCE_STATES && valenceStates.isEmpty())
                throw new SandboxException("element " + symbol + " needs valence states");
        }

        public boolean usesElectronCount()
        {
            return rule == Rule.ELECTRON_COUNT;
        }
    }

    private static final Map<String, Element> ELEMENTS = buildElements();

    private ElementTable()
    {
    }

    public static Optional<Element> find(String symbol)
    {
        if (symbol == null || symbol.isBlank()) return Optional.empty();
        return Optional.ofNullable(ELEMENTS.get(canonicalSymbol(symbol)));
    }

    public static boolean isKnown(String symbol)
    {
        return find(symbol).isPresent();
    }

    public static Element require(String symbol)
    {
        return find(symbol).orElseThrow(() -> new SandboxException("unknown element '" + symbol + "'"));
    }

    /** Atomic mass in g/mol; isotopes with an explicit mass number use that number. */
    public static double massOf(Atom atom)
    {
        if (atom == null) throw new SandboxException("atom must not be null");
        if (atom.massNumber() > 0) return atom.massNumber();
        return require(atom.element()).atomicMass();
    }

    public static double atomicMass(String symbol)
    {
        return require(symbol).atomicMass();
    }

    /**
     * Canonical element spelling: first letter upper case, remainder lower case,
     * e.g. {@code "cl"/"CL" -> "Cl"}. Known symbols are returned exactly as
     * declared by the table; unknown symbols keep the normalized spelling so
     * violations can report them.
     */
    public static String canonicalSymbol(String raw)
    {
        if (raw == null || raw.isBlank()) throw new SandboxException("element symbol must not be blank");
        String trimmed = raw.trim();
        String normalized = trimmed.substring(0, 1).toUpperCase(Locale.ROOT)
                + trimmed.substring(1).toLowerCase(Locale.ROOT);
        Element known = ELEMENTS.get(normalized);
        return known == null ? normalized : known.symbol();
    }

    /** All known elements, sorted by symbol. */
    public static Map<String, Element> elements()
    {
        return Collections.unmodifiableMap(new TreeMap<>(ELEMENTS));
    }

    public static Set<String> symbols()
    {
        return Collections.unmodifiableSet(new TreeMap<>(ELEMENTS).keySet());
    }

    private static Map<String, Element> buildElements()
    {
        Map<String, Element> elements = new LinkedHashMap<>();
        electron(elements, "H", 1.008, 1, 1);
        electron(elements, "B", 10.81, 3, 4);
        electron(elements, "C", 12.011, 4, 4);
        electron(elements, "N", 14.007, 5, 4);
        electron(elements, "O", 15.999, 6, 3);
        electron(elements, "F", 18.998, 7, 2);
        electron(elements, "Si", 28.085, 4, 6);
        electron(elements, "P", 30.974, 5, 6);
        electron(elements, "S", 32.06, 6, 6);
        electron(elements, "Cl", 35.45, 7, 7);
        electron(elements, "Se", 78.971, 6, 6);
        electron(elements, "Br", 79.904, 7, 7);
        electron(elements, "Te", 127.60, 6, 6);
        electron(elements, "I", 126.904, 7, 7);

        states(elements, "Li", 6.94, 1, 1, 1);
        states(elements, "Na", 22.990, 1, 1, 1);
        states(elements, "K", 39.098, 1, 1, 1);
        states(elements, "Rb", 85.468, 1, 1, 1);
        states(elements, "Cs", 132.905, 1, 1, 1);
        states(elements, "Mg", 24.305, 2, 2, 2);
        states(elements, "Ca", 40.078, 2, 2, 2);
        states(elements, "Sr", 87.62, 2, 2, 2);
        states(elements, "Ba", 137.327, 2, 2, 2);
        states(elements, "Al", 26.982, 3, 6, 3);
        states(elements, "Fe", 55.845, 8, 6, 2, 3);
        states(elements, "Cu", 63.546, 11, 6, 1, 2);
        states(elements, "Zn", 65.38, 12, 6, 2);
        states(elements, "Ag", 107.868, 11, 6, 1);
        states(elements, "Ni", 58.693, 10, 6, 2);
        states(elements, "Co", 58.933, 9, 6, 2, 3);
        states(elements, "Mn", 54.938, 7, 7, 2, 4, 7);
        states(elements, "Cr", 51.996, 6, 6, 2, 3, 6);
        states(elements, "Pb", 207.2, 4, 6, 2, 4);
        states(elements, "Sn", 118.710, 4, 6, 2, 4);
        states(elements, "Hg", 200.592, 2, 4, 1, 2);
        states(elements, "Au", 196.967, 11, 4, 1, 3);
        states(elements, "Pt", 195.084, 10, 6, 2, 4);
        states(elements, "Ti", 47.867, 4, 6, 3, 4);
        return Collections.unmodifiableMap(elements);
    }

    private static void electron(Map<String, Element> elements,
                                 String symbol,
                                 double mass,
                                 int valenceElectrons,
                                 int maxBonds)
    {
        elements.put(symbol, new Element(symbol, mass, valenceElectrons, maxBonds, Rule.ELECTRON_COUNT, Set.of()));
    }

    private static void states(Map<String, Element> elements,
                               String symbol,
                               double mass,
                               int valenceElectrons,
                               int maxBonds,
                               Integer... valenceStates)
    {
        elements.put(symbol, new Element(symbol, mass, valenceElectrons, maxBonds, Rule.VALENCE_STATES,
                Set.of(valenceStates)));
    }
}
