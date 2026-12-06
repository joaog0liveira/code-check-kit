package dev.codecheckkit.gate.tests;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Os relatórios de uma suíte. Só contam os que a execução criou ou alterou; o kit não apaga nada. */
final class ReportFiles {

    private record Stamp(FileTime modified, long size) {}

    private ReportFiles() {}

    /** O estado dos arquivos que casam com os padrões. Links não são seguidos. */
    static Map<Path, Object> snapshot(Path base, List<String> patterns) throws IOException {
        Map<Path, Object> found = new TreeMap<>();
        if (patterns.isEmpty() || !Files.isDirectory(base)) {
            return found;
        }
        List<PathMatcher> matchers = new ArrayList<>();
        for (String pattern : patterns) {
            matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + pattern));
            // "**/x" em Java não casa com "x" na própria pasta.
            if (pattern.startsWith("**/")) {
                matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + pattern.substring(3)));
            }
        }
        Files.walkFileTree(base, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                String name = dir.equals(base) ? "" : dir.getFileName().toString();
                return name.equals(".git") || name.equals("node_modules") || attributes.isOther()
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                Path relative = base.relativize(file);
                if (attributes.isRegularFile() && matchers.stream().anyMatch(matcher -> matcher.matches(relative))) {
                    found.put(file, new Stamp(attributes.lastModifiedTime(), attributes.size()));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) {
                return FileVisitResult.CONTINUE;
            }
        });
        return found;
    }

    static List<Path> changed(Map<Path, Object> before, Map<Path, Object> after) {
        Map<Path, Object> changed = new LinkedHashMap<>(after);
        changed.entrySet().removeIf(entry -> entry.getValue().equals(before.get(entry.getKey())));
        return List.copyOf(changed.keySet());
    }
}
