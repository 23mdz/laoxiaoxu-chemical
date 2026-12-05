package com.chemical.core.sandbox;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.sandbox.Product.RegistrationStatus;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-3: the sandbox {@link ReactionTemplate}s are applied to the real
 * {@link SpeciesStructureIndex} built from {@code data/chemical/substances}
 * (the same 25 authored structures the P3.6-2b data test covers).
 *
 * <p>Four authored templates are exercised on real registered substrates:
 * aromatic chlorination (benzene, toluene, phenol), aromatic nitration
 * (benzene, toluene, phenol), alcohol dehydration (ethanol) and alkene
 * hydrogenation (ethene, styrene). Products are mapped by canonical structure
 * key: benzene maps to the registered chlorobenzene/nitrobenzene, styrene maps
 * to the registered ethylbenzene, while structures the catalog does not know
 * (chlorotoluene, nitrotoluene, ethane, ...) must come back explicitly
 * {@link RegistrationStatus#UNREGISTERED} with no fabricated properties.</p>
 */
class ReactionTemplateDataTest
{
    private static final Path DATA_DIR = dataDir();
    private static DataSpeciesCatalog catalog;
    private static SpeciesStructureIndex index;
    private static MolecularGraphTransformation transformation;

    // ------------------------------------------------------------------ loading --

    private static Path dataDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }

    private static List<Path> jsonFiles(Path directory)
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonArray entries(Path file)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    @BeforeAll
    static void loadRealIndex()
    {
        List<Substance> substances = new ArrayList<>();
        Map<String, SpeciesExtras> extras = new LinkedHashMap<>();
        for (Path file : jsonFiles(DATA_DIR.resolve("substances")))
        {
            for (JsonElement element : entries(file))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                substances.add((Substance) substance);
                extras.put(substance.id(), DataSpeciesCatalog.parseExtras(object, substance.formula()));
            }
        }
        catalog = DataSpeciesCatalog.of(substances, extras);
        index = SpeciesStructureIndex.of(catalog);
        transformation = new MolecularGraphTransformation(index, new FunctionalGroupMatcher());
    }

    // ------------------------------------------------------------- templates --

    /** Nitric acid HO-NO2 as the hydrogen-normalized graph convention expects it. */
    private static FunctionalGroupPattern nitricAcidPattern()
    {
        return FunctionalGroupPattern.builder("nitric_acid", "Nitric acid")
                .description("HO-NO2 with the charge-separated nitro group")
                .atom(PatternAtom.builder("n").element("N").charge(1).degree(3).build())
                .atom(PatternAtom.builder("o1").element("O").charge(0).degree(1).build())
                .atom(PatternAtom.builder("o2").element("O").charge(-1).degree(1).build())
                .atom(PatternAtom.builder("o3").element("O").charge(0).implicitHydrogens(1).degree(1).build())
                .bond("n", "o1", 2)
                .bond("n", "o2", 1)
                .bond("n", "o3", 1)
                .build();
    }

    private static MolecularGraph nitricAcid()
    {
        return MolecularGraph.builder()
                .atom("N", 1, 0)
                .atom("O", 0, 0)
                .atom("O", -1, 0)
                .atom("O", 0, 1)
                .bond(0, 1, 2)
                .bond(0, 2, 1)
                .bond(0, 3, 1)
                .build();
    }

    /** Ar-H + HNO3 -> Ar-NO2 + H2O, authored for this data test. */
    private static ReactionTemplate aromaticNitration()
    {
        return ReactionTemplate.builder("aromatic_nitration", "Aromatic nitration")
                .description("Ar-H + HNO3 -> Ar-NO2 + H2O (mixed-acid conditions)")
                .substrate("ring", SandboxTemplates.aromaticRingCH(), 0)
                .substrate("nitric_acid", nitricAcidPattern(), 1)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .map("n", "p_n")
                .map("o1", "p_o1")
                .map("o2", "p_o2")
                .addBond("p_c", "p_n", 1)
                .changeImplicitHydrogens("p_c", -1)
                .byproduct("water", SandboxTemplates.water())
                .conditions(ReactionConditions.temperature(280.0, 400.0).withCatalyst("H2SO4"))
                .build();
    }

    private static MolecularGraph chlorine()
    {
        return MolecularGraph.builder().atom("Cl").atom("Cl").bond(0, 1, 1).build();
    }

    private static MolecularGraph hydrogen()
    {
        return MolecularGraph.builder().atom("H").atom("H").bond(0, 1, 1).build();
    }

    private static Reactant registered(String id)
    {
        SpeciesDescriptor descriptor = catalog.require(new SpeciesId(id));
        return Reactant.of(descriptor);
    }

    // ----------------------------------------------------------- chlorination --

    @Test
    void realIndexIsBuiltFromTheAuthoredStructures()
    {
        assertEquals(25, index.size(),
                "the real species catalog carries the 25 P3.6-2b molecule structures");
        assertEquals(catalog.size() - 25, index.skipped(),
                "only species without an authored structure are skipped");
        assertEquals("benzene", index.find(registered("benzene").graph()).orElseThrow().id().value());
    }

    @Test
    void aromaticChlorinationMapsBenzeneAndLeavesUnregisteredIsomersExplicit()
    {
        TransformationRun benzene = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(registered("benzene"), Reactant.of(chlorine())));
        assertTrue(benzene.applied(), () -> benzene.violations().toString());
        assertEquals(1, benzene.mainProducts().size());
        Product chlorobenzene = benzene.mainProducts().get(0);
        assertEquals("chlorobenzene", chlorobenzene.speciesId().orElseThrow().value(),
                "the real index must map the product to the registered chlorobenzene");
        assertEquals("C6H5Cl", chlorobenzene.formula().hillFormula());
        assertEquals(RegistrationStatus.REGISTERED, chlorobenzene.registrationStatus());
        assertEquals(1, benzene.byproducts().size());
        Product hcl = benzene.byproducts().get(0);
        assertEquals("ClH", hcl.formula().hillFormula());
        assertEquals(RegistrationStatus.UNREGISTERED, hcl.registrationStatus(),
                "hydrogen chloride has no authored structure in the catalog, so it stays unregistered");
        assertTrue(hcl.properties().isEmpty(), "the sandbox never fabricates properties");

        TransformationRun toluene = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(registered("toluene"), Reactant.of(chlorine())));
        assertTrue(toluene.applied(), () -> toluene.violations().toString());
        assertEquals(3, toluene.mainProducts().size(),
                "the same template gives the three ring positions of toluene");
        for (Product product : toluene.mainProducts())
        {
            assertEquals("C7H7Cl", product.formula().hillFormula());
            assertEquals(RegistrationStatus.UNREGISTERED, product.registrationStatus(),
                    "chlorotoluene is not registered: the product must not be guessed");
            assertTrue(product.speciesId().isEmpty());
            assertTrue(product.properties().isEmpty());
        }
        Set<String> tolueneIds = ids(toluene.mainProducts());
        assertFalse(tolueneIds.contains("chlorobenzene"), "the substrate skeleton must be carried over");

        TransformationRun phenol = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(registered("phenol"), Reactant.of(chlorine())));
        assertTrue(phenol.applied(), () -> phenol.violations().toString());
        assertEquals(3, phenol.mainProducts().size());
        for (Product product : phenol.mainProducts())
        {
            assertEquals("C6H5ClO", product.formula().hillFormula());
            assertEquals(RegistrationStatus.UNREGISTERED, product.registrationStatus());
        }
        for (Product first : benzene.mainProducts())
            for (Product second : toluene.mainProducts())
                assertFalse(first.canonicalKey().equals(second.canonicalKey()),
                        "different substrates must give different products");
    }

    // -------------------------------------------------------------- nitration --

    @Test
    void aromaticNitrationMapsBenzeneToRegisteredNitrobenzene()
    {
        TransformationRun benzene = transformation.applyAt(aromaticNitration(),
                List.of(registered("benzene"), Reactant.of(nitricAcid())), 350.0, 101_325.0);
        assertTrue(benzene.applied(), () -> benzene.violations().toString());
        assertEquals(1, benzene.mainProducts().size());
        Product nitrobenzene = benzene.mainProducts().get(0);
        assertEquals("nitrobenzene", nitrobenzene.speciesId().orElseThrow().value(),
                "the charge-separated nitro group must canonicalize to the registered nitrobenzene");
        assertEquals("C6H5NO2", nitrobenzene.formula().hillFormula());
        assertEquals(RegistrationStatus.REGISTERED, nitrobenzene.registrationStatus());
        assertEquals(1, benzene.byproducts().size());
        assertEquals("water", benzene.byproducts().get(0).speciesId().orElseThrow().value());

        TransformationRun toluene = transformation.applyAt(aromaticNitration(),
                List.of(registered("toluene"), Reactant.of(nitricAcid())), 350.0, 101_325.0);
        assertTrue(toluene.applied(), () -> toluene.violations().toString());
        assertEquals(3, toluene.mainProducts().size(), "ortho/meta/para ring positions");
        for (Product product : toluene.mainProducts())
        {
            assertEquals("C7H7NO2", product.formula().hillFormula());
            assertEquals(RegistrationStatus.UNREGISTERED, product.registrationStatus(),
                    "the catalog stores nitrotoluene only as a lumped species without a structure");
            assertTrue(product.properties().isEmpty());
        }
    }

    // ------------------------------------------------------------ dehydration --

    @Test
    void alcoholDehydrationMapsEthanolToRegisteredEtheneAndWater()
    {
        TransformationRun ethanol = transformation.applyAt(SandboxTemplates.alcoholDehydration(),
                List.of(registered("ethanol")), 500.0, 101_325.0);
        assertTrue(ethanol.applied(), () -> ethanol.violations().toString());
        assertEquals(1, ethanol.mainProducts().size());
        assertEquals("ethene", ethanol.mainProducts().get(0).speciesId().orElseThrow().value());
        assertEquals("C2H4", ethanol.mainProducts().get(0).formula().hillFormula());
        assertEquals(RegistrationStatus.REGISTERED, ethanol.mainProducts().get(0).registrationStatus());
        assertEquals(1, ethanol.byproducts().size());
        assertEquals("water", ethanol.byproducts().get(0).speciesId().orElseThrow().value());
        assertEquals(RegistrationStatus.REGISTERED, ethanol.byproducts().get(0).registrationStatus());

        // cross-substrate negative control: no C-C-OH fragment without a beta carbon
        MolecularGraph methanol = MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("O", 0, 1)
                .bond(0, 1, 1)
                .build();
        TransformationRun methanolRun = transformation.apply(SandboxTemplates.alcoholDehydration(),
                List.of(Reactant.of(methanol)));
        assertFalse(methanolRun.matched(), "the aliphatic C-C-OH pattern must not match methanol");
        assertTrue(methanolRun.products().isEmpty());
    }

    // ----------------------------------------------------------- hydrogenation --

    @Test
    void alkeneHydrogenationMapsStyreneToRegisteredEthylbenzene()
    {
        TransformationRun ethene = transformation.applyAt(SandboxTemplates.alkeneHydrogenation(),
                List.of(registered("ethene"), Reactant.of(hydrogen())), 320.0, 101_325.0);
        assertTrue(ethene.applied(), () -> ethene.violations().toString());
        assertEquals(1, ethene.mainProducts().size());
        Product ethane = ethene.mainProducts().get(0);
        assertEquals("C2H6", ethane.formula().hillFormula());
        assertEquals(RegistrationStatus.UNREGISTERED, ethane.registrationStatus(),
                "ethane has no authored structure: the product must remain unregistered");
        assertTrue(ethane.properties().isEmpty());

        TransformationRun styrene = transformation.applyAt(SandboxTemplates.alkeneHydrogenation(),
                List.of(registered("styrene"), Reactant.of(hydrogen())), 320.0, 101_325.0);
        assertTrue(styrene.applied(), () -> styrene.violations().toString());
        assertEquals(3, styrene.mainProducts().size(),
                "the C=C pattern matches the vinyl group and both Kekule ring double bonds of the "
                        + "real styrene structure (a documented limitation of the graph-only matcher)");
        Product ethylbenzene = styrene.mainProducts().stream().filter(Product::registered)
                .findFirst().orElseThrow(
                        () -> new IllegalStateException("no registered product: " + styrene.mainProducts()));
        assertEquals("ethylbenzene", ethylbenzene.speciesId().orElseThrow().value(),
                "the vinyl site maps to the registered ethylbenzene");
        assertEquals("C8H10", ethylbenzene.formula().hillFormula());
        assertEquals(RegistrationStatus.REGISTERED, ethylbenzene.registrationStatus());
        assertEquals(2, styrene.unregisteredProducts().size(),
                "the ring hydrogenation products are not registered and must not be guessed");
        for (Product product : styrene.unregisteredProducts())
            assertTrue(product.properties().isEmpty(), "no fabricated properties");
        assertFalse(ethane.canonicalKey().equals(ethylbenzene.canonicalKey()),
                "different substrates must give different products");
    }

    private static Set<String> ids(List<Product> products)
    {
        return products.stream()
                .map(product -> product.speciesId().map(SpeciesId::value).orElse("<unregistered>"))
                .collect(Collectors.toSet());
    }
}
