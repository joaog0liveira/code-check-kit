package dev.codecheckkit.gate.policy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.memory.Lesson;
import dev.codecheckkit.gate.memory.MemoryBook;
import dev.codecheckkit.gate.rules.BusinessRule;
import dev.codecheckkit.gate.rules.RuleBook;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** O que um pull request mudou em arquivos que decidem o que o gate verifica. */
final class Changes {

    private static final Set<String> POLICY_FILES = Set.of(".codecheck/config.json", ".codecheck/excecoes.json",
            ".codecheck/regras.md", ".codecheck/memoria.md");
    private static final List<String> POLICY_FOLDERS = List.of(".codecheck/semgrep/", ".codecheck/frozen/",
            ".github/workflows/");
    private static final Set<String> IGNORE_FILES = Set.of(".gitleaksignore", ".semgrepignore", ".trivyignore");
    private static final List<String> ANNOTATIONS = List.of("@MaxQueries", "@PublicEndpoint");

    private Changes() {}

    static List<String> since(Path project, GitRepo repo, String ref) throws IOException {
        List<String> changes = new ArrayList<>();
        for (Map.Entry<String, String> change : repo.changes(ref).entrySet()) {
            String path = change.getKey();
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (POLICY_FILES.contains(path) || POLICY_FOLDERS.stream().anyMatch(path::startsWith)
                    || IGNORE_FILES.contains(name)) {
                changes.add(path + " (" + label(change.getValue()) + ")");
            }
        }
        changes.addAll(annotations(repo, ref));
        changes.addAll(rules(project, repo, ref));
        changes.addAll(lessons(project, repo, ref));
        return changes;
    }

    private static String label(String status) {
        return switch (status) {
            case "A" -> "adicionado";
            case "D" -> "removido";
            default -> "alterado";
        };
    }

    private static List<String> annotations(GitRepo repo, String ref) throws IOException {
        Set<String> found = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> file : repo.addedLines(ref).entrySet()) {
            if (!file.getKey().endsWith(".java")) {
                continue;
            }
            for (String annotation : ANNOTATIONS) {
                if (file.getValue().stream().anyMatch(line -> line.contains(annotation))) {
                    found.add(annotation + " acrescentada em " + file.getKey());
                }
            }
        }
        return List.copyOf(found);
    }

    /** Regra de negócio confirmada que sumiu, voltou a rascunho ou trocou de teste. */
    private static List<String> rules(Path project, GitRepo repo, String ref) throws IOException {
        List<String> changes = new ArrayList<>();
        String before = repo.show(ref, ".codecheck/regras.md").orElse(null);
        if (before == null) {
            return changes;
        }
        Map<String, BusinessRule> now = new LinkedHashMap<>();
        try {
            RuleBook.read(project).ifPresent(rules -> rules.forEach(rule -> now.put(rule.id(), rule)));
            for (BusinessRule old : RuleBook.parseText(before)) {
                BusinessRule current = now.get(old.id());
                if (old.confirmed() && (current == null || !current.confirmed() || !current.tests().equals(old.tests()))) {
                    changes.add("regra de negócio confirmada " + (current == null ? "removida" : "alterada") + ": "
                            + old.id());
                }
            }
        } catch (ConfigException e) {
            changes.add("regras.md não pôde ser comparado: " + e.getMessage());
        }
        return changes;
    }

    /** Lição aprovada que sumiu ou voltou a proposta: o padrão dela deixa de rodar. */
    private static List<String> lessons(Path project, GitRepo repo, String ref) throws IOException {
        List<String> changes = new ArrayList<>();
        String before = repo.show(ref, ".codecheck/memoria.md").orElse(null);
        if (before == null) {
            return changes;
        }
        Set<String> approved = Set.of();
        try {
            if (Files.exists(project.resolve(".codecheck/memoria.md"))) {
                approved = MemoryBook.parseText(Files.readString(project.resolve(".codecheck/memoria.md"),
                        StandardCharsets.UTF_8)).stream().filter(Lesson::approved).map(Lesson::id)
                        .collect(Collectors.toSet());
            }
            for (Lesson old : MemoryBook.parseText(before)) {
                if (old.approved() && !approved.contains(old.id())) {
                    changes.add("lição aprovada removida ou voltou a proposta: " + old.id());
                }
            }
        } catch (ConfigException e) {
            changes.add("memoria.md não pôde ser comparado: " + e.getMessage());
        }
        return changes;
    }
}
