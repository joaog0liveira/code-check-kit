package dev.codecheckkit.gate.scanners;

import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.memory.Lesson;
import dev.codecheckkit.gate.memory.MemoryBook;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Regras Semgrep que o projeto aprendeu, em {@code .codecheck/semgrep/nome.yaml}. Só rodam as citadas por uma lição
 * aprovada ({@code virou: padrao nome}); as demais aparecem como aviso.
 */
final class ProjectPatterns {

    /** {@code directory} é nulo quando nenhuma regra deve rodar. */
    record Prepared(Path directory, List<String> warnings) {}

    private ProjectPatterns() {}

    static Prepared prepare(ScanContext context) throws IOException {
        Path project = context.projectDir();
        Set<String> cited = new LinkedHashSet<>();
        MemoryBook.read(project).ifPresent(lessons -> lessons.stream()
                .filter(lesson -> lesson.approved() && lesson.pattern() != null).map(Lesson::pattern)
                .forEach(cited::add));
        Path source = project.resolve(".codecheck").resolve("semgrep");
        List<String> warnings = new ArrayList<>();
        if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            try (Stream<Path> files = Files.list(source)) {
                for (Path file : files.sorted().toList()) {
                    String name = file.getFileName().toString();
                    String lower = name.toLowerCase(Locale.ROOT);
                    boolean rule = lower.endsWith(".yaml") || lower.endsWith(".yml");
                    if (rule && !cited.contains(name.substring(0, name.lastIndexOf('.')))) {
                        warnings.add("regra do projeto sem lição aprovada, não executada: " + name);
                    }
                }
            }
        }
        if (cited.isEmpty()) {
            return new Prepared(null, List.copyOf(warnings));
        }
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Faltam as regras do projeto em .codecheck/semgrep: " + String.join(", ", cited));
        }
        Path target = Files.createDirectories(context.outDir().resolve("regras-projeto"));
        Path realProject = project.toRealPath();
        for (String name : cited) {
            Path file = source.resolve(name + ".yaml");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().startsWith(realProject)) {
                throw new IOException("A lição aprovada cita o padrão '" + name + "', mas "
                        + ".codecheck/semgrep/" + name + ".yaml não existe ou não é um arquivo comum.");
            }
            Files.copy(file, target.resolve(name + ".yaml"), StandardCopyOption.REPLACE_EXISTING);
        }
        return new Prepared(target, List.copyOf(warnings));
    }
}
