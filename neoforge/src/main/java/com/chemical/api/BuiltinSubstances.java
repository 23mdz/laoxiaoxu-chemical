package com.chemical.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shipped substance catalog used to pre-register Chemical's 208 built-in
 * substances in the public ownership registry (V17.1).
 *
 * <p>The table is generated from the four shipped data files
 * ({@code builtin.json}, {@code p4_ions.json}, {@code p4_soap.json},
 * {@code urotropine.json}); {@code BuiltinSubstancesTest} keeps it in sync
 * with the JSON data. Keeping the table in Java makes the public API
 * initializable without Minecraft, Forge or a resource class loader.
 * The owner of every definition is {@code chemical}.</p>
 */
final class BuiltinSubstances
{
    /** Number of shipped built-in substances. */
    static final int COUNT = 208;

    /** id, formula, state, English name and Chinese name, tab separated. */
    private static final String[] TABLE = {
        "water\tH2O\tliquid\tWater\t水",
        "hydrogen\tH2\tgas\tHydrogen\t氢气",
        "oxygen\tO2\tgas\tOxygen\t氧气",
        "nitrogen\tN2\tgas\tNitrogen\t氮气",
        "carbon_dioxide\tCO2\tgas\tCarbon Dioxide\t二氧化碳",
        "ammonia\tNH3\tgas\tAmmonia\t氨气",
        "chlorine\tCl2\tgas\tChlorine\t氯气",
        "hydrogen_chloride\tHCl\tgas\tHydrogen Chloride\t氯化氢",
        "hydrochloric_acid\tHCl(aq)\tliquid\tHydrochloric Acid\t盐酸",
        "sulfuric_acid\tH2SO4\tliquid\tSulfuric Acid\t硫酸",
        "nitric_acid\tHNO3\tliquid\tNitric Acid\t硝酸",
        "phosphoric_acid\tH3PO4\tliquid\tPhosphoric Acid\t磷酸",
        "acetic_acid\tCH3COOH\tliquid\tAcetic Acid\t乙酸",
        "sodium_hydroxide\tNaOH\tsolid\tSodium Hydroxide\t氢氧化钠",
        "sodium_bicarbonate\tNaHCO3\tsolid\tSodium Bicarbonate\t碳酸氢钠",
        "sodium_carbonate\tNa2CO3\tsolid\tSodium Carbonate\t碳酸钠",
        "sodium_chloride\tNaCl\tsolid\tSodium Chloride\t氯化钠",
        "calcium_carbonate\tCaCO3\tsolid\tCalcium Carbonate\t碳酸钙",
        "calcium_hydroxide\tCa(OH)2\tsolid\tCalcium Hydroxide\t氢氧化钙",
        "calcium_oxide\tCaO\tsolid\tCalcium Oxide\t氧化钙",
        "copper_sulfate\tCuSO4\tsolid\tCopper Sulfate\t硫酸铜",
        "copper_sulfate_hydrate\tCuSO4·5H2O\tsolid\tCopper Sulfate Pentahydrate\t五水合硫酸铜",
        "iodine\tI2\tsolid\tIodine\t碘",
        "sulfur\tS\tsolid\tSulfur\t硫",
        "carbon\tC\tsolid\tCarbon\t碳",
        "iron\tFe\tsolid\tIron\t铁",
        "zinc\tZn\tsolid\tZinc\t锌",
        "copper\tCu\tsolid\tCopper\t铜",
        "ethanol\tC2H5OH\tliquid\tEthanol\t乙醇",
        "methanol\tCH3OH\tliquid\tMethanol\t甲醇",
        "benzene\tC6H6\tliquid\tBenzene\t苯",
        "toluene\tC7H8\tliquid\tToluene\t甲苯",
        "acetone\tC3H6O\tliquid\tAcetone\t丙酮",
        "diethyl_ether\tC4H10O\tliquid\tDiethyl Ether\t乙醚",
        "glycerin\tC3H8O3\tliquid\tGlycerin\t甘油",
        "glucose\tC6H12O6\tsolid\tGlucose\t葡萄糖",
        "sucrose\tC12H22O11\tsolid\tSucrose\t蔗糖",
        "urea\tCH4N2O\tsolid\tUrea\t尿素",
        "methane\tCH4\tgas\tMethane\t甲烷",
        "ethene\tC2H4\tgas\tEthene\t乙烯",
        "ethyne\tC2H2\tgas\tEthyne\t乙炔",
        "formaldehyde\tCH2O\tgas\tFormaldehyde\t甲醛",
        "acetaldehyde\tC2H4O\tliquid\tAcetaldehyde\t乙醛",
        "ethyl_acetate\tC4H8O2\tliquid\tEthyl Acetate\t乙酸乙酯",
        "hexane\tC6H14\tliquid\tHexane\t己烷",
        "hydrogen_peroxide\tH2O2\tliquid\tHydrogen Peroxide\t过氧化氢",
        "silver_nitrate\tAgNO3\tsolid\tSilver Nitrate\t硝酸银",
        "potassium_permanganate\tKMnO4\tsolid\tPotassium Permanganate\t高锰酸钾",
        "phenol\tC6H6O\tsolid\tPhenol\t苯酚",
        "mercury\tHg\tliquid\tMercury\t汞",
        "bromine\tBr2\tliquid\tBromine\t溴",
        "carbonic_acid\tH2CO3\tliquid\tCarbonic Acid\t碳酸",
        "sodium_sulfate\tNa2SO4\tsolid\tSodium Sulfate\t硫酸钠",
        "calcium_chloride\tCaCl2\tsolid\tCalcium Chloride\t氯化钙",
        "sodium_acetate\tCH3COONa\tsolid\tSodium Acetate\t乙酸钠",
        "ammonium_chloride\tNH4Cl\tsolid\tAmmonium Chloride\t氯化铵",
        "nitrobenzene\tC6H5NO2\tliquid\tNitrobenzene\t硝基苯",
        "zinc_sulfate\tZnSO4\tsolid\tZinc Sulfate\t硫酸锌",
        "propane\tC3H8\tgas\tPropane\t丙烷",
        "butane\tC4H10\tgas\tButane\t丁烷",
        "pentane\tC5H12\tliquid\tPentane\t戊烷",
        "heptane\tC7H16\tliquid\tHeptane\t庚烷",
        "octane\tC8H18\tliquid\tOctane\t辛烷",
        "cyclohexane\tC6H12\tliquid\tCyclohexane\t环己烷",
        "propene\tC3H6\tgas\tPropene\t丙烯",
        "propyne\tC3H4\tgas\tPropyne\t丙炔",
        "xylene\tC8H10\tliquid\tXylene\t二甲苯",
        "styrene\tC8H8\tliquid\tStyrene\t苯乙烯",
        "aniline\tC6H7N\tliquid\tAniline\t苯胺",
        "benzoic_acid\tC7H6O2\tsolid\tBenzoic Acid\t苯甲酸",
        "naphthalene\tC10H8\tsolid\tNaphthalene\t萘",
        "isopropanol\tC3H8O\tliquid\tIsopropanol\t异丙醇",
        "butanol\tC4H10O\tliquid\tButanol\t正丁醇",
        "ethylene_glycol\tC2H6O2\tliquid\tEthylene Glycol\t乙二醇",
        "thf\tC4H8O\tliquid\tTetrahydrofuran\t四氢呋喃",
        "benzaldehyde\tC7H6O\tliquid\tBenzaldehyde\t苯甲醛",
        "cyclohexanone\tC6H10O\tliquid\tCyclohexanone\t环己酮",
        "formic_acid\tCH2O2\tliquid\tFormic Acid\t甲酸",
        "oxalic_acid\tC2H2O4\tsolid\tOxalic Acid\t草酸",
        "citric_acid\tC6H8O7\tsolid\tCitric Acid\t柠檬酸",
        "lactic_acid\tC3H6O3\tliquid\tLactic Acid\t乳酸",
        "methyl_acetate\tC3H6O2\tliquid\tMethyl Acetate\t乙酸甲酯",
        "butyl_acetate\tC6H12O2\tliquid\tButyl Acetate\t乙酸丁酯",
        "methylamine\tCH5N\tgas\tMethylamine\t甲胺",
        "acetamide\tC2H5NO\tsolid\tAcetamide\t乙酰胺",
        "glycine\tC2H5NO2\tsolid\tGlycine\t甘氨酸",
        "alanine\tC3H7NO2\tsolid\tAlanine\t丙氨酸",
        "chloroform\tCHCl3\tliquid\tChloroform\t三氯甲烷",
        "dichloromethane\tCH2Cl2\tliquid\tDichloromethane\t二氯甲烷",
        "carbon_tetrachloride\tCCl4\tliquid\tCarbon Tetrachloride\t四氯化碳",
        "acetonitrile\tC2H3N\tliquid\tAcetonitrile\t乙腈",
        "pyridine\tC5H5N\tliquid\tPyridine\t吡啶",
        "carbon_disulfide\tCS2\tliquid\tCarbon Disulfide\t二硫化碳",
        "ammonium_nitrate\tNH4NO3\tsolid\tAmmonium Nitrate\t硝酸铵",
        "potassium_nitrate\tKNO3\tsolid\tPotassium Nitrate\t硝酸钾",
        "hydrogen_sulfide\tH2S\tgas\tHydrogen Sulfide\t硫化氢",
        "sulfur_dioxide\tSO2\tgas\tSulfur Dioxide\t二氧化硫",
        "carbon_monoxide\tCO\tgas\tCarbon Monoxide\t一氧化碳",
        "acetic_anhydride\tC4H6O3\tliquid\tAcetic Anhydride\t乙酸酐",
        "sodium_benzoate\tC7H5NaO2\tsolid\tSodium Benzoate\t苯甲酸钠",
        "magnesium\tMg\tsolid\tMagnesium\t镁",
        "aluminium\tAl\tsolid\tAluminium\t铝",
        "silver\tAg\tsolid\tSilver\t银",
        "sodium\tNa\tsolid\tSodium\t钠",
        "potassium\tK\tsolid\tPotassium\t钾",
        "calcium\tCa\tsolid\tCalcium\t钙",
        "hydrogen_bromide\tHBr\tgas\tHydrogen Bromide\t溴化氢",
        "hydrogen_cyanide\tHCN\tliquid\tHydrogen Cyanide\t氰化氢",
        "nitric_oxide\tNO\tgas\tNitric Oxide\t一氧化氮",
        "nitrogen_dioxide\tNO2\tgas\tNitrogen Dioxide\t二氧化氮",
        "chloromethane\tCH3Cl\tgas\tChloromethane\t氯甲烷",
        "bromoethane\tC2H5Br\tliquid\tBromoethane\t溴乙烷",
        "dibromoethane\tC2H4Br2\tliquid\t1,2-Dibromoethane\t1,2-二溴乙烷",
        "chlorobenzene\tC6H5Cl\tliquid\tChlorobenzene\t氯苯",
        "ethylbenzene\tC8H10\tliquid\tEthylbenzene\t乙苯",
        "benzenesulfonic_acid\tC6H6O3S\tsolid\tBenzenesulfonic Acid\t苯磺酸",
        "tribromophenol\tC6H3Br3O\tsolid\t2,4,6-Tribromophenol\t2,4,6-三溴苯酚",
        "sodium_phenoxide\tC6H5NaO\tsolid\tSodium Phenoxide\t苯酚钠",
        "ethylamine\tC2H7N\tgas\tEthylamine\t乙胺",
        "ethylammonium_chloride\tC2H8ClN\tsolid\tEthylammonium Chloride\t氯化乙铵",
        "ethyl_benzoate\tC9H10O2\tliquid\tEthyl Benzoate\t苯甲酸乙酯",
        "aluminium_chloride\tAlCl3\tsolid\tAluminium Chloride\t氯化铝",
        "aluminium_nitrate\tAl(NO3)3\tsolid\tAluminium Nitrate\t硝酸铝",
        "iron_dichloride\tFeCl2\tsolid\tIron(II) Chloride\t氯化亚铁",
        "iron_trichloride\tFeCl3\tsolid\tIron(III) Chloride\t氯化铁",
        "magnesium_chloride\tMgCl2\tsolid\tMagnesium Chloride\t氯化镁",
        "copper_nitrate\tCu(NO3)2\tsolid\tCopper(II) Nitrate\t硝酸铜",
        "zinc_chloride\tZnCl2\tsolid\tZinc Chloride\t氯化锌",
        "barium_chloride\tBaCl2\tsolid\tBarium Chloride\t氯化钡",
        "barium_sulfate\tBaSO4\tsolid\tBarium Sulfate\t硫酸钡",
        "silver_chloride\tAgCl\tsolid\tSilver Chloride\t氯化银",
        "sodium_nitrate\tNaNO3\tsolid\tSodium Nitrate\t硝酸钠",
        "chloroauric_acid\tHAuCl4\tsolid\tChloroauric Acid\t氯金酸",
        "manganese_dioxide\tMnO2\tsolid\tManganese Dioxide\t二氧化锰",
        "gold\tAu\tsolid\tGold\t金",
        "potassium_hydrogen_sulfate\tKHSO4\tsolid\tPotassium Hydrogen Sulfate\t硫酸氢钾",
        "nitrotoluene\tC7H7NO2\tliquid\tNitrotoluene\t硝基甲苯",
        "glyceryl_tristearate\tC57H110O6\tsolid\tGlyceryl Tristearate\t硬脂酸甘油酯（油脂）",
        "sodium_stearate\tC18H35NaO2\tsolid\tSodium Stearate\t硬脂酸钠（肥皂）",
        "glycine_hydrochloride\tC2H6ClNO2\tsolid\tGlycine Hydrochloride\t甘氨酸盐酸盐",
        "benzyl_alcohol\tC7H8O\tliquid\tBenzyl Alcohol\t苯甲醇",
        "sodium_salicylate\tC7H5NaO3\tsolid\tSodium Salicylate\t水杨酸钠",
        "salicylic_acid\tC7H6O3\tsolid\tSalicylic Acid\t水杨酸",
        "sodium_thiosulfate\tNa2S2O3\tsolid\tSodium Thiosulfate\t硫代硫酸钠",
        "sodium_iodide\tNaI\tsolid\tSodium Iodide\t碘化钠",
        "sodium_tetrathionate\tNa2S4O6\tsolid\tSodium Tetrathionate\t连四硫酸钠",
        "sodium_ethoxide\tC2H5NaO\tsolid\tSodium Ethoxide\t乙醇钠",
        "polystyrene\tC8H8\tsolid\tPolystyrene\t聚苯乙烯",
        "fructose\tC6H12O6\tsolid\tFructose\t果糖",
        "ethane\tC2H6\tgas\tEthane\t乙烷",
        "chloroethane\tC2H5Cl\tgas\tChloroethane\t氯乙烷",
        "propanol\tC3H8O\tliquid\tPropan-1-ol\t正丙醇",
        "sulfur_trioxide\tSO3\tliquid\tSulfur Trioxide\t三氧化硫",
        "sulfurous_acid\tH2SO3\tliquid\tSulfurous Acid\t亚硫酸",
        "ethyl_acetoacetate\tC6H10O3\tliquid\tEthyl Acetoacetate\t乙酰乙酸乙酯",
        "glycylglycine\tC4H8N2O3\tsolid\tGlycylglycine\t甘氨酰甘氨酸（二肽）",
        "acetyl_chloride\tC2H3ClO\tliquid\tAcetyl Chloride\t乙酰氯",
        "acetophenone\tC8H8O\tliquid\tAcetophenone\t苯乙酮",
        "aluminium_sulfate\tAl2(SO4)3\tsolid\tAluminium Sulfate\t硫酸铝",
        "iron_nitrate\tFe(NO3)3\tsolid\tIron(III) Nitrate\t硝酸铁",
        "iron_sulfate\tFeSO4\tsolid\tIron(II) Sulfate\t硫酸亚铁",
        "caesium\tCs\tsolid\tCaesium\t铯",
        "nickel\tNi\tsolid\tNickel\t镍",
        "lead\tPb\tsolid\tLead\t铅",
        "sodium_hypochlorite\tNaClO\tliquid\tSodium Hypochlorite\t次氯酸钠",
        "nitrous_oxide\tN2O\tgas\tNitrous Oxide\t一氧化二氮",
        "lead_nitrate\tPb(NO3)2\tsolid\tLead(II) Nitrate\t硝酸铅",
        "potassium_iodide\tKI\tsolid\tPotassium Iodide\t碘化钾",
        "sodium_bromide\tNaBr\tsolid\tSodium Bromide\t溴化钠",
        "silver_bromide\tAgBr\tsolid\tSilver Bromide\t溴化银",
        "lead_iodide\tPbI2\tsolid\tLead(II) Iodide\t碘化铅",
        "iron_hydroxide\tFe(OH)3\tsolid\tIron(III) Hydroxide\t氢氧化铁",
        "copper_hydroxide\tCu(OH)2\tsolid\tCopper(II) Hydroxide\t氢氧化铜",
        "polyethylene\tC2H4\tsolid\tPolyethylene\t聚乙烯",
        "aluminium_hydroxide\tAl(OH)3\tsolid\tAluminium Hydroxide\t氢氧化铝",
        "crotonaldehyde\tC4H6O\tliquid\tCrotonaldehyde\t巴豆醛",
        "phenyl_acetate\tC8H8O2\tliquid\tPhenyl Acetate\t乙酸苯酯",
        "acetylsalicylic_acid\tC9H8O4\tsolid\tAcetylsalicylic Acid (Aspirin)\t乙酰水杨酸（阿司匹林）",
        "acetate\tC2H3O2\tliquid\tAcetate\t乙酸根",
        "aluminium3\tAl\tliquid\tAluminium Ion\t铝离子",
        "ammonium\tNH4\tliquid\tAmmonium\t铵根",
        "barium_ion\tBa\tliquid\tBarium Ion\t钡离子",
        "bicarbonate\tHCO3\tliquid\tBicarbonate\t碳酸氢根",
        "bromide\tBr\tliquid\tBromide\t溴离子",
        "calcium_ion\tCa\tliquid\tCalcium Ion\t钙离子",
        "carbonate\tCO3\tliquid\tCarbonate\t碳酸根",
        "chloride\tCl\tliquid\tChloride\t氯离子",
        "copper2\tCu\tliquid\tCopper(II) Ion\t铜离子",
        "hydrogen_ion\tH\tliquid\tHydrogen Ion\t氢离子",
        "hydroxide\tOH\tliquid\tHydroxide\t氢氧根",
        "hypochlorite\tClO\tliquid\tHypochlorite\t次氯酸根",
        "iodide\tI\tliquid\tIodide\t碘离子",
        "iron2\tFe\tliquid\tIron(II) Ion\t亚铁离子",
        "iron3\tFe\tliquid\tIron(III) Ion\t三价铁离子",
        "magnesium_ion\tMg\tliquid\tMagnesium Ion\t镁离子",
        "nitrate\tNO3\tliquid\tNitrate\t硝酸根",
        "phosphate\tPO4\tliquid\tPhosphate\t磷酸根",
        "potassium_ion\tK\tliquid\tPotassium Ion\t钾离子",
        "silver_ion\tAg\tliquid\tSilver Ion\t银离子",
        "sodium_ion\tNa\tliquid\tSodium Ion\t钠离子",
        "sulfate\tSO4\tliquid\tSulfate\t硫酸根",
        "zinc2\tZn\tliquid\tZinc Ion\t锌离子",
        "vegetable_oil\tC57H104O6\tliquid\tVegetable Oil\t植物油",
        "sodium_oleate\tC18H33NaO2\tsolid\tSodium Oleate\t油酸钠",
        "urotropine\tC6H12N4\tsolid\tUrotropine\t乌洛托品",
        "ammonium_hydroxide\tNH5O\tliquid\tAmmonium Hydroxide\t氨水",
        "paraformaldehyde\tCH2O\tsolid\tParaformaldehyde\t多聚甲醛",
        "hexamine_oligomer\tC12H24N8\tliquid\tHexamine Oligomer\t乌洛托品低聚物",
    };

    private BuiltinSubstances()
    {
    }

    private static final List<SubstanceOwnership.Definition> DEFINITIONS = buildDefinitions();

    static List<SubstanceOwnership.Definition> definitions()
    {
        return DEFINITIONS;
    }

    private static List<SubstanceOwnership.Definition> buildDefinitions()
    {
        List<SubstanceOwnership.Definition> definitions = new ArrayList<>(TABLE.length);
        for (String row : TABLE)
        {
            String[] fields = row.split("\\t", -1);
            if (fields.length != 5)
                throw new IllegalStateException("bad built-in substance row: " + row);
            Map<String, String> attributes = new LinkedHashMap<>();
            attributes.put("formula", fields[1]);
            attributes.put("state", fields[2]);
            if (!fields[3].isBlank()) attributes.put("name_en", fields[3]);
            if (!fields[4].isBlank()) attributes.put("name_zh", fields[4]);
            definitions.add(new SubstanceOwnership.Definition(
                    NamespacedId.parse("chemical:" + fields[0]), "chemical",
                    Collections.unmodifiableMap(attributes)));
        }
        if (definitions.size() != COUNT)
            throw new IllegalStateException("built-in substance table has " + definitions.size()
                    + " entries, expected " + COUNT);
        return List.copyOf(definitions);
    }
}
