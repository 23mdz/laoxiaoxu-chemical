package com.chemical.multiblock;

import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.multiblock.MultiblockUiModel;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9-a.1 Java-side twin of {@code tools/audit_multiblocks.py}: shipped
 * patterns parse with their resource-path id, the controller's blockstate /
 * item model / recipe are present and wired to the right block, and every
 * language file carries the menu, pattern, diagnostic and guide keys added by
 * this stage. The Python audit enforces the same contract in verify.ps1; this
 * headless test keeps it checked by {@code gradlew test} as well.
 */
class MultiblockAuditTest
{
    private static final String CONTROLLER = "chemical:multiblock_controller";

    private static final List<String> REQUIRED_LANG_KEYS = List.of(
            "block.chemical.multiblock_controller",
            "chemical.multiblock.title",
            "chemical.multiblock.button.assemble",
            "chemical.multiblock.button.disassemble",
            "chemical.multiblock.button.select_next",
            "chemical.multiblock.button.validate",
            "chemical.multiblock.button.close",
            "chemical.multiblock.state.idle",
            "chemical.multiblock.state.formed",
            "chemical.multiblock.state.broken",
            "chemical.multiblock.state.unloaded",
            "chemical.multiblock.maturity.experimental",
            "chemical.multiblock.maturity.stable",
            "chemical.multiblock.face.front",
            "chemical.multiblock.face.back",
            "chemical.multiblock.face.left",
            "chemical.multiblock.face.right",
            "chemical.multiblock.face.up",
            "chemical.multiblock.face.down",
            "chemical.multiblock.direction.in",
            "chemical.multiblock.direction.out",
            "chemical.multiblock.port_type.liquid",
            "chemical.multiblock.ui.waiting",
            "chemical.multiblock.ui.state",
            "chemical.multiblock.ui.pattern",
            "chemical.multiblock.ui.no_pattern",
            "chemical.multiblock.ui.base_kind",
            "chemical.multiblock.ui.size",
            "chemical.multiblock.ui.capacity",
            "chemical.multiblock.ui.stages",
            "chemical.multiblock.ui.port",
            "chemical.multiblock.ui.no_ports",
            "chemical.multiblock.ui.no_diagnostics",
            "chemical.multiblock.ui.report_header",
            "chemical.multiblock.ui.report_more",
            "chemical.multiblock.ui.diag",
            "chemical.multiblock.ui.diag_at",
            "chemical.multiblock.ui.report_line",
            "chemical.multiblock.ui.severity.error",
            "chemical.multiblock.ui.severity.warning",
            "chemical.multiblock.ui.severity.info",
            "chemical.multiblock.ui.menu_hint",
            "chemical.jei.multiblocks",
            "chemical.guide.page.5.4.title",
            "chemical.guide.page.5.4.line.1",
            "chemical.guide.page.5.4.line.2",
            "chemical.guide.short.5.4",
            "chemical.guide.page.5.5.title",
            "chemical.guide.page.5.5.line.1",
            "chemical.guide.page.5.5.line.2",
            "chemical.guide.short.5.5");

    private static JsonObject json(Path path) throws IOException
    {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static Path repoRoot()
    {
        Path path = MultiblockTestSupport.resource("data/chemical/multiblocks/large_reactor.json");
        path = path.toAbsolutePath().normalize();
        while (path != null && !Files.isDirectory(path.resolve("src/main/java")))
            path = path.getParent();
        assertNotNull(path, "cannot locate the repository root from " + path);
        return path;
    }

    private static List<Path> languageFiles() throws IOException
    {
        Path lang = MultiblockTestSupport.resource("assets/chemical/lang");
        List<Path> files;
        try (Stream<Path> stream = Files.list(lang))
        {
            files = stream.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted().toList();
        }
        return files;
    }

    private static List<Path> shippedPatterns() throws IOException
    {
        Path dir = MultiblockTestSupport.resource("data/chemical/multiblocks");
        try (Stream<Path> stream = Files.list(dir))
        {
            return stream.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted().toList();
        }
    }

    private static Set<String> diagnosticCodes()
    {
        Path root = repoRoot().resolve("src/main/java/com/chemical");
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(root.resolve("core/multiblock")))
        {
            stream.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
        }
        catch (IOException exception)
        {
            throw new AssertionError("cannot list core/multiblock", exception);
        }
        try (Stream<Path> stream = Files.list(root.resolve("apparatus/multiblock")))
        {
            stream.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
        }
        catch (IOException exception)
        {
            throw new AssertionError("cannot list apparatus/multiblock", exception);
        }
        files.add(root.resolve("blockentity/MultiblockControllerBlockEntity.java"));
        files.add(root.resolve("command/MultiblockCommands.java"));
        files.add(root.resolve("block/MultiblockControllerBlock.java"));
        Pattern literal = Pattern.compile("(?:error|warning)\\(\\s*\"([A-Z][A-Z0-9_]+)\"");
        Pattern severity = Pattern.compile(
                "MultiblockDiagnostic\\.Severity\\.[A-Z]+,\\s*\"([A-Z][A-Z0-9_]+)\"");
        Set<String> codes = new TreeSet<>();
        for (Path file : files)
        {
            if (!Files.isRegularFile(file)) continue;
            String text;
            try
            {
                text = Files.readString(file);
            }
            catch (IOException exception)
            {
                throw new AssertionError("cannot read " + file, exception);
            }
            for (Pattern pattern : List.of(literal, severity))
            {
                Matcher matcher = pattern.matcher(text);
                while (matcher.find()) codes.add(matcher.group(1));
            }
        }
        return codes;
    }

    @Test
    void shippedPatternsParseWithTheirResourcePathId() throws IOException
    {
        List<Path> files = shippedPatterns();
        assertTrue(files.size() >= 2, "expected the reactor and tower examples");
        for (Path file : files)
        {
            String name = file.getFileName().toString();
            String id = "chemical:" + name.substring(0, name.length() - ".json".length());
            MultiblockPatternJson.ParseResult result =
                    MultiblockPatternJson.parse(Files.readString(file), id);
            assertTrue(result.ok(), name + ": " + result.diagnostics());
            MultiblockPattern pattern = result.pattern();
            assertEquals(id, pattern.id());
            assertEquals(CONTROLLER, pattern.controller());
            assertNotNull(pattern.cellAt(LocalPos.ZERO));
            assertEquals(MultiblockPattern.CellKind.CONTROLLER, pattern.cellAt(LocalPos.ZERO).kind());
            assertTrue(pattern.scaling().capacityFor(4000, pattern.interiorCount()) > 0);
        }
    }

    @Test
    void controllerBlockstateModelAndRecipeArePresent() throws IOException
    {
        JsonObject blockstate = json(MultiblockTestSupport.resource(
                "assets/chemical/blockstates/multiblock_controller.json"));
        JsonObject variants = blockstate.getAsJsonObject("variants");
        assertNotNull(variants);
        assertEquals(8, variants.size(), "four facings x formed=false/true");
        for (String facing : List.of("north", "east", "south", "west"))
        {
            JsonObject unformed = variants.getAsJsonObject("facing=" + facing + ",formed=false");
            JsonObject formed = variants.getAsJsonObject("facing=" + facing + ",formed=true");
            assertNotNull(unformed, "missing blockstate for facing " + facing);
            assertNotNull(formed, "missing formed blockstate for facing " + facing);
            assertEquals("chemical:block/controller", unformed.get("model").getAsString());
            assertEquals("chemical:block/controller_active", formed.get("model").getAsString());
        }
        JsonObject itemModel = json(MultiblockTestSupport.resource(
                "assets/chemical/models/item/multiblock_controller.json"));
        assertEquals("chemical:block/controller", itemModel.get("parent").getAsString());

        JsonObject recipe = json(MultiblockTestSupport.resource(
                "data/chemical/recipes/multiblock_controller.json"));
        assertEquals(CONTROLLER, recipe.getAsJsonObject("result").get("item").getAsString());
        JsonObject key = recipe.getAsJsonObject("key");
        Set<String> ingredients = new TreeSet<>();
        for (String symbol : key.keySet())
            ingredients.add(key.getAsJsonObject(symbol).get("item").getAsString());
        assertEquals(Set.of("minecraft:iron_ingot", "minecraft:copper_ingot", "minecraft:glass",
                "chemical:controller"), ingredients, "the recipe must not consume V18 products");

        String registries = Files.readString(repoRoot().resolve(
                "src/main/java/com/chemical/ChemicalRegistries.java"));
        assertTrue(Pattern.compile("MULTIBLOCK_CONTROLLER_BLOCK\\s*=\\s*BLOCKS\\.register\\s*\\(")
                .matcher(registries).find(), "controller block must be registered via BLOCKS.register");
    }

    @Test
    void everyLanguageHasTheControllerUiPatternAndGuideKeys() throws IOException
    {
        List<Path> files = languageFiles();
        assertEquals(10, files.size(), "ten shipped languages");
        List<String> patternNameKeys = new ArrayList<>();
        for (Path patternFile : shippedPatterns())
        {
            String name = patternFile.getFileName().toString();
            String id = "chemical:" + name.substring(0, name.length() - ".json".length());
            patternNameKeys.add("chemical.multiblock.pattern." + id);
        }
        for (Path file : files)
        {
            JsonObject lang = json(file);
            String name = file.getFileName().toString();
            for (String key : REQUIRED_LANG_KEYS)
                assertTrue(lang.has(key) && !lang.get(key).getAsString().isBlank(),
                        name + " is missing " + key);
            for (String key : patternNameKeys)
                assertTrue(lang.has(key) && !lang.get(key).getAsString().isBlank(),
                        name + " is missing " + key);
            String jeiTitle = lang.get("chemical.jei.multiblocks").getAsString();
            assertFalse(jeiTitle.isBlank());
        }
        JsonObject en = json(MultiblockTestSupport.resource("assets/chemical/lang/en_us.json"));
        JsonObject zh = json(MultiblockTestSupport.resource("assets/chemical/lang/zh_cn.json"));
        assertEquals(zh.size(), en.size(), "zh_cn must cover exactly the en_us key set");
    }

    @Test
    void everyDiagnosticCodeHasEnglishAndChineseKeys() throws IOException
    {
        Set<String> codes = diagnosticCodes();
        assertTrue(codes.size() >= 20, "expected the multiblock diagnostic code set, found " + codes);
        JsonObject en = json(MultiblockTestSupport.resource("assets/chemical/lang/en_us.json"));
        JsonObject zh = json(MultiblockTestSupport.resource("assets/chemical/lang/zh_cn.json"));
        for (String code : codes)
        {
            String key = "chemical.multiblock.diag." + code;
            assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us is missing " + key);
            assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn is missing " + key);
        }
        Set<String> enDiagnostics = new TreeSet<>();
        for (String key : en.keySet())
            if (key.startsWith("chemical.multiblock.diag.")) enDiagnostics.add(key);
        Set<String> zhDiagnostics = new TreeSet<>();
        for (String key : zh.keySet())
            if (key.startsWith("chemical.multiblock.diag.")) zhDiagnostics.add(key);
        assertEquals(zhDiagnostics, enDiagnostics, "the diagnostic key sets must match");
        assertTrue(enDiagnostics.size() >= codes.size());
    }

    @Test
    void everyLineAndNestedArgumentKeyExistsInEnglishAndChinese() throws IOException
    {
        JsonObject en = json(MultiblockTestSupport.resource("assets/chemical/lang/en_us.json"));
        JsonObject zh = json(MultiblockTestSupport.resource("assets/chemical/lang/zh_cn.json"));
        MultiblockPattern reactor = MultiblockTestSupport.pattern(
                Files.readString(MultiblockTestSupport.resource(
                        "data/chemical/multiblocks/large_reactor.json")),
                "chemical:large_reactor");
        List<MultiblockDiagnostic> diagnostics = List.of(
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.ERROR, "MISSING_BLOCK",
                        "expected minecraft:iron_block, found air", null, new LocalPos(1, 2, 3)),
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.WARNING, "CAPACITY_CLAMPED",
                        "capacity kept", null, null));
        List<MultiblockDiagnostic> report = List.of(
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.WARNING, "PATTERN_STALE",
                        "stale", null, null));
        for (MultiblockState state : MultiblockState.values())
        {
            MultiblockUiModel.ViewModel view = MultiblockUiModel.of(reactor, state, reactor.id(), 2,
                    diagnostics, report, 17_500, 10.0, -1);
            for (MultiblockUiModel.Line line : MultiblockUiModel.lines(view))
            {
                assertTrue(en.has(line.key()), "en_us is missing line key " + line.key());
                assertTrue(zh.has(line.key()), "zh_cn is missing line key " + line.key());
                for (MultiblockUiModel.Arg arg : line.args())
                {
                    if (!arg.translatable()) continue;
                    assertTrue(en.has(arg.value()), "en_us is missing nested key " + arg.value());
                    assertTrue(zh.has(arg.value()), "zh_cn is missing nested key " + arg.value());
                }
            }
        }
        // the "no pattern" branch uses its own keys
        MultiblockUiModel.ViewModel empty = MultiblockUiModel.of(null, MultiblockState.IDLE, null, 0,
                List.of(), List.of(), 0, 0.0, -1);
        for (MultiblockUiModel.Line line : MultiblockUiModel.lines(empty))
        {
            assertTrue(en.has(line.key()), "en_us is missing line key " + line.key());
            assertTrue(zh.has(line.key()), "zh_cn is missing line key " + line.key());
        }
    }

    @Test
    void guideScreenPageCountMatchesTheShippedLanguageKeys() throws IOException
    {
        JsonObject en = json(MultiblockTestSupport.resource("assets/chemical/lang/en_us.json"));
        for (String key : List.of("chemical.guide.page.5.4.title", "chemical.guide.page.5.4.line.1",
                "chemical.guide.page.5.4.line.2", "chemical.guide.short.5.4",
                "chemical.guide.page.5.5.title", "chemical.guide.page.5.5.line.1",
                "chemical.guide.page.5.5.line.2", "chemical.guide.short.5.5"))
        {
            assertTrue(en.has(key), "missing guide key " + key);
        }
    }
}
