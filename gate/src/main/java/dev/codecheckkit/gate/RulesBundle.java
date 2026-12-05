package dev.codecheckkit.gate;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;

/** Extrai as regras empacotadas para uma pasta temporária que o Docker consiga montar. */
final class RulesBundle implements AutoCloseable {

    private final Path directory;

    private RulesBundle(Path directory) {
        this.directory = directory;
    }

    static RulesBundle extract() throws IOException {
        URL marker = RulesBundle.class.getResource("/rules/gitleaks/gitleaks.toml");
        if (marker == null) {
            throw new IOException("As regras não estão no pacote do kit.");
        }
        RulesBundle bundle = new RulesBundle(Files.createTempDirectory("codecheck-regras-"));
        try {
            var uri = marker.toURI();
            if (uri.getScheme().equals("jar")) {
                try (FileSystem jar = FileSystems.newFileSystem(uri, Map.of())) {
                    bundle.copy(jar.getPath("/rules"));
                }
            } else {
                bundle.copy(Path.of(uri).getParent().getParent());
            }
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        return bundle;
    }

    Path directory() {
        return directory;
    }

    private void copy(Path source) throws IOException {
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path target = directory.resolve(source.relativize(file).toString());
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
            }
        }
    }

    @Override
    public void close() throws IOException {
        Directories.delete(directory);
    }
}
