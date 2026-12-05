package dev.codecheckkit.gate.scanners;

import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.git.GitRepo;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Arquivos do projeto: os que o Git acompanha ou, sem Git, todos menos pastas geradas. */
public final class ProjectFiles {

    private static final Set<String> GENERATED = Set.of(".git", ".codecheck", "target", "build", "node_modules");

    private ProjectFiles() {}

    public static List<Path> list(ScanContext context) throws IOException {
        Path root = context.projectDir();
        GitRepo repo = new GitRepo(root, context.runner());
        if (repo.isRepository()) {
            return repo.projectFiles();
        }
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                return !dir.equals(root) && GENERATED.contains(dir.getFileName().toString())
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile()) {
                    files.add(root.relativize(file));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return files;
    }
}
