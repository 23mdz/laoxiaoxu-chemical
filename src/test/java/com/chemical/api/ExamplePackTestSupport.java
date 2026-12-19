package com.chemical.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

/** Locates and copies the read-only V17 example pack for tests. */
final class ExamplePackTestSupport
{
    private ExamplePackTestSupport()
    {
    }

    static Path locate(String relative)
    {
        Path direct = Path.of(relative);
        if (Files.isDirectory(direct)) return direct.toAbsolutePath().normalize();
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve(relative);
            if (Files.isDirectory(nested)) return nested.toAbsolutePath().normalize();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    static Path examplePack()
    {
        return locate("docs/developers/example-pack");
    }

    /** Copies the example pack to {@code target} and returns the copy. */
    static Path copyTo(Path target) throws IOException
    {
        Path source = examplePack();
        try (Stream<Path> walk = Files.walk(source))
        {
            for (Path path : walk.toList())
            {
                Path destination = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path))
                {
                    Files.createDirectories(destination);
                }
                else
                {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return target;
    }

    static void replaceText(Path file, String from, String to) throws IOException
    {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (!text.contains(from))
            throw new IllegalStateException("fixture text not found in " + file + ": " + from);
        Files.writeString(file, text.replace(from, to), StandardCharsets.UTF_8);
    }
}
