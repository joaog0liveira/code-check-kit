package dev.codecheckkit.gate.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** Copia um projeto de exemplo. Arquivos {@code .fixture} perdem o sufixo. */
public final class Fixtures {

    private static final Path ROOT = Path.of("..", "fixtures").toAbsolutePath().normalize();

    private Fixtures() {}

    public static void copy(String name, Path target) throws IOException {
        Path source = ROOT.resolve(name);
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path destination = target.resolve(source.relativize(file).toString().replaceFirst("\\.fixture$", ""));
                Files.createDirectories(destination.getParent());
                Files.copy(file, destination);
            }
        }
    }
}
