package com.chemical.content;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Hot content-pack reload for server commands (P3.9-23).
 *
 * <p>The loader normally runs once at game start. This service adds the
 * in-game path: validate every pack below a directory first, and only when all
 * of them are valid run the data reloader and register the packs. A rejected
 * pack therefore leaves the currently loaded content untouched (the reloader
 * is never called and no registry is mutated); a successful call can inject a
 * new substance/pattern/template/channel reaction into a running server.</p>
 *
 * <p>The service itself imports no Minecraft classes, so the exact validation
 * and registration sequence is covered by plain JUnit. The command resolves
 * the directory and passes {@code ChemicalMod::reloadData} as the reloader.</p>
 */
public final class ContentReload
{
    /** Default directory the command scans: {@code <game-dir>/config/chemical/content}. */
    public static final String DEFAULT_DIRECTORY = "config/chemical/content";
    private static final String MANIFEST = "content_pack.json";

    private ContentReload()
    {
    }

    /**
     * Result of one hot reload.
     *
     * @param directory   resolved directory that was scanned
     * @param reloadedData true when the data reloader ran before registration
     * @param success     true only when all packs were valid and applied
     * @param packs       number of packs applied
     * @param removed     ids removed by the packs' manifests
     * @param errors      bounded error lines (validation or apply failures)
     * @param warnings    non-fatal notes (bounded)
     */
    public record Result(Path directory,
                         boolean reloadedData,
                         boolean success,
                         int packs,
                         int substances,
                         int reactions,
                         int patterns,
                         int templates,
                         int routes,
                         int removed,
                         List<String> errors,
                         List<String> warnings)
    {
        public Result
        {
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** One-line summary for chat/console. */
        public String summary()
        {
            return packs + " pack(s), " + substances + " substance(s), " + reactions
                    + " reaction(s), " + patterns + " group(s), " + templates
                    + " template(s), " + routes + " route(s), removed=" + removed;
        }
    }

    /** Resolves a user-supplied directory (absolute, or relative to the server working directory). */
    public static Path resolveDirectory(String raw)
    {
        String text = raw == null || raw.isBlank() ? DEFAULT_DIRECTORY : raw.trim();
        return Path.of(text).toAbsolutePath().normalize();
    }

    /**
     * Validates and loads every pack below {@code directory}.
     *
     * <p>If {@code directory} itself contains {@code content_pack.json} it is one
     * pack; otherwise every direct child directory with that file is a pack.
     * All packs are parsed and validated before {@code dataReloader} runs, so an
     * invalid pack cannot destroy the content that is already loaded.</p>
     */
    public static Result reload(Path directory, Runnable dataReloader)
    {
        Objects.requireNonNull(directory, "directory");
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Path base = directory.toAbsolutePath().normalize();
        if (!Files.isDirectory(base))
        {
            errors.add("content directory not found: " + base);
            return failure(base, errors, warnings);
        }
        List<Path> packDirs;
        try
        {
            packDirs = discoverPackDirectories(base);
        }
        catch (IOException e)
        {
            errors.add("cannot list content directory " + base + ": " + e.getMessage());
            return failure(base, errors, warnings);
        }
        if (packDirs.isEmpty())
        {
            errors.add("no content pack found below " + base
                    + " (expected " + MANIFEST + " in the directory or one level below)");
            return failure(base, errors, warnings);
        }

        // validate first: ContentPack.load parses and checks everything without
        // touching the global registries, so a bad pack keeps the old content
        List<ContentPack> packs = new ArrayList<>();
        for (Path packDir : packDirs)
        {
            try
            {
                ContentPack pack = ContentPack.load(packDir);
                if (ContentPackRuntime.controlPlane().isPackDisabled(pack.packId()))
                {
                    warnings.add(packDir.getFileName() + ": pack '" + pack.packId()
                            + "' is disabled by config/chemical/content_packs.json; skipped");
                    continue;
                }
                packs.add(pack);
                warnings.addAll(pack.warnings());
            }
            catch (ContentPackException e)
            {
                for (String problem : e.problems())
                    errors.add(packDir.getFileName() + ": " + problem);
            }
            catch (RuntimeException | LinkageError e)
            {
                errors.add(packDir.getFileName() + ": content pack load failed: " + message(e));
            }
        }
        if (!errors.isEmpty())
            return failure(base, errors, warnings);

        // P1b: the data reloader and the pack applications form one batch. The
        // whole-state snapshot before the reloader lets a failed apply restore
        // the content that was live before the reload (global tables, runtime,
        // registry and the loader's bookkeeping).
        ContentPackTransaction.GlobalSnapshot before = ContentPackTransaction.captureGlobal();
        if (dataReloader != null)
        {
            try
            {
                dataReloader.run();
            }
            catch (RuntimeException | LinkageError e)
            {
                ContentPackTransaction.restoreGlobal(before);
                errors.add("data reload failed before registering content packs: " + message(e));
                return new Result(base, false, false, 0, 0, 0, 0, 0, 0, 0, errors, warnings);
            }
            catch (Error e)
            {
                ContentPackTransaction.restoreGlobal(before);
                throw e;
            }
        }

        int substances = 0;
        int reactions = 0;
        int patterns = 0;
        int templates = 0;
        int routes = 0;
        int removed = 0;
        int applied = 0;
        for (ContentPack pack : packs)
        {
            // same deletion-then-register ordering as the boot-time loader, but
            // inside one pack transaction: a failed apply rolls its deletions
            // back; any failure rolls the whole batch back below.
            ContentPackLoadReport report;
            try
            {
                report = ContentPackLoader.applyTransactional(pack);
            }
            catch (RuntimeException | LinkageError e)
            {
                ContentPackTransaction.restoreGlobal(before);
                errors.add(pack.packId() + ": content pack apply failed: " + message(e));
                warnings.add("content reload rolled back: previous content restored");
                return new Result(base, false, false, 0, 0, 0, 0, 0, 0, 0,
                        bounded(errors), bounded(warnings));
            }
            catch (Error e)
            {
                ContentPackTransaction.restoreGlobal(before);
                throw e;
            }
            substances += report.loadedCount(ContentPackLoadReport.SUBSTANCES);
            reactions += report.loadedCount(ContentPackLoadReport.REACTIONS);
            patterns += report.loadedCount(ContentPackLoadReport.FUNCTIONAL_GROUPS);
            templates += report.loadedCount(ContentPackLoadReport.REACTION_TEMPLATES);
            routes += report.loadedCount(ContentPackLoadReport.ROUTES);
            removed += report.removedIds().size();
            warnings.addAll(report.warnings());
            if (report.hasErrors())
            {
                for (String error : report.errors()) errors.add(pack.packId() + ": " + error);
            }
            else
            {
                applied++;
            }
        }
        if (!errors.isEmpty())
        {
            ContentPackTransaction.restoreGlobal(before);
            warnings.add("content reload rolled back: previous content restored");
            return new Result(base, false, false, 0, 0, 0, 0, 0, 0, 0,
                    bounded(errors), bounded(warnings));
        }
        return new Result(base, dataReloader != null, errors.isEmpty(), applied,
                substances, reactions, patterns, templates, routes, removed, errors, warnings);
    }

    private static List<Path> discoverPackDirectories(Path base) throws IOException
    {
        if (Files.isRegularFile(base.resolve(MANIFEST)))
            return List.of(base);
        List<Path> packDirs = new ArrayList<>();
        try (var children = Files.list(base))
        {
            for (Path child : children.sorted(Comparator.comparing(path -> path.getFileName().toString())).toList())
                if (Files.isDirectory(child) && Files.isRegularFile(child.resolve(MANIFEST)))
                    packDirs.add(child);
        }
        return List.copyOf(packDirs);
    }

    private static Result failure(Path base, List<String> errors, List<String> warnings)
    {
        return new Result(base, false, false, 0, 0, 0, 0, 0, 0, 0,
                bounded(errors), bounded(warnings));
    }

    private static List<String> bounded(List<String> lines)
    {
        return lines.size() <= ContentPackLoadReport.MAX_REPORT_ENTRIES
                ? List.copyOf(lines)
                : List.copyOf(lines.subList(0, ContentPackLoadReport.MAX_REPORT_ENTRIES));
    }

    private static String message(Throwable error)
    {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
