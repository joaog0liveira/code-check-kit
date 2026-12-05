package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.process.DockerCommand;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vulnerabilidades em dependências e configurações inseguras de infraestrutura. */
public class TrivyScanner implements Scanner {

    private static final String ID = "trivy";
    private static final int FINDINGS = 10;
    private static final List<String> NODE_LOCKS = List.of("package-lock.json", "yarn.lock", "pnpm-lock.yaml");
    private static final Pattern REPOSITORY_ERROR =
            Pattern.compile("\\[pom\\] Repository error\\s+err=\"([^\\s\"]+)");
    private static final Pattern SUPPRESSION = Pattern.compile("(#|//|/\\*)\\s*(trivy|tfsec):ignore:");

    private final Path mavenRepository;

    public TrivyScanner() {
        this(Path.of(System.getProperty("user.home"), ".m2", "repository"));
    }

    /** O cache local evita baixar os mesmos POMs a cada análise, o que leva o Maven Central a bloquear o IP. */
    public TrivyScanner(Path mavenRepository) {
        this.mavenRepository = mavenRepository;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean runsIn(Mode mode) {
        return mode == Mode.FULL;
    }

    @Override
    public CheckResult run(ScanContext context) throws IOException {
        List<Path> files = ProjectFiles.list(context);
        String lockProblem = missingGradleLock(context.projectDir(), files);
        if (lockProblem == null) {
            lockProblem = missingNodeLock(context.projectDir(), files);
        }
        if (lockProblem != null) {
            return CheckResult.notRun(ID, lockProblem);
        }
        Path report = context.outDir().resolve("trivy.json");
        Files.deleteIfExists(report);
        DockerCommand docker = DockerCommand.image(context.images().trivy());
        if (Files.isDirectory(mavenRepository)) {
            docker.readOnly(mavenRepository, "/root/.m2/repository");
        }
        ProcessOutcome outcome = context.runner().run(docker
                .readOnly(context.projectDir(), "/src")
                .writable(context.outDir(), "/out")
                .volume("codecheck-trivy-cache", "/root/.cache/trivy")
                .network(true)
                .args("fs", "--scanners", "vuln,misconfig", "--list-all-pkgs", "--exit-code", String.valueOf(FINDINGS),
                        "--disable-telemetry", "--skip-version-check", "--skip-dirs", ".codecheck", "--ignorefile=",
                        "--debug", "--format", "json", "--output", "/out/trivy.json", "/src")
                .build(), Duration.ofMinutes(20));
        if (outcome.timedOut()) {
            return CheckResult.notRun(ID, "Tempo esgotado.");
        }
        if (outcome.exitCode() != 0 && outcome.exitCode() != FINDINGS) {
            return CheckResult.notRun(ID,
                    "O Trivy terminou com erro (saída " + outcome.exitCode() + "). " + Tail.of(outcome.stderr()));
        }
        JsonNode json = Reports.read(report).filter(JsonNode::isObject).orElse(null);
        if (json == null) {
            return CheckResult.notRun(ID, "O relatório está ausente ou ilegível.");
        }
        Set<String> unresolved = new LinkedHashSet<>();
        Matcher errors = REPOSITORY_ERROR.matcher(outcome.stderr());
        while (errors.find()) {
            unresolved.add(errors.group(1));
        }
        if (!unresolved.isEmpty()) {
            return CheckResult.notRun(ID, "Dependências que não puderam ser resolvidas: " + String.join(", ", unresolved));
        }
        JsonNode results = json.path("Results");
        List<Path> poms = files.stream().filter(file -> name(file).equals("pom.xml")).toList();
        PomDependencies.Declared declared;
        try {
            declared = PomDependencies.declared(context.projectDir(), poms);
        } catch (IOException e) {
            return CheckResult.notRun(ID, e.getMessage());
        }
        String gap = uncovered(declared.required(), results);
        if (gap != null) {
            return CheckResult.notRun(ID, gap);
        }
        if (results.isEmpty()) {
            return CheckResult.notRun(ID, "Nada foi analisado: nenhum manifesto de dependências nem infraestrutura.");
        }

        List<String> blocking = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (JsonNode result : results) {
            String target = result.path("Target").asText("?");
            for (JsonNode item : result.path("Vulnerabilities")) {
                String fixed = item.path("FixedVersion").asText("");
                add(item, blocking, warnings, item.path("VulnerabilityID").asText() + " " + item.path("PkgName").asText()
                        + "@" + item.path("InstalledVersion").asText()
                        + (fixed.isEmpty() ? " (sem correção publicada) " : " (corrigido em " + fixed + ") ") + target);
            }
            for (JsonNode item : result.path("Misconfigurations")) {
                if (item.path("Status").asText("FAIL").equals("FAIL")) {
                    int line = item.path("CauseMetadata").path("StartLine").asInt(0);
                    add(item, blocking, warnings,
                            item.path("ID").asText() + " " + target + (line > 0 ? ":" + line : ""));
                }
            }
        }
        boolean reported = !blocking.isEmpty() || !warnings.isEmpty();
        if ((outcome.exitCode() == FINDINGS) != reported) {
            return CheckResult.notRun(ID, "A saída " + outcome.exitCode() + " não combina com o relatório.");
        }
        declared.skipped().forEach((dependency, reason) ->
                warnings.add("dependência não analisada pelo Trivy (" + reason + "): " + dependency));
        blocking.addAll(suppressions(context.projectDir(), files));
        if (blocking.isEmpty() && warnings.isEmpty()) {
            return CheckResult.passed(ID, 0);
        }
        List<String> evidence = new ArrayList<>(blocking);
        evidence.addAll(warnings);
        return CheckResult.found(ID, !blocking.isEmpty(), warnings.size(), evidence);
    }

    private static void add(JsonNode item, List<String> blocking, List<String> warnings, String line) {
        String severity = item.path("Severity").asText();
        (severity.equals("HIGH") || severity.equals("CRITICAL") ? blocking : warnings).add(line);
    }

    private static String missingGradleLock(Path root, List<Path> files) {
        for (Path file : files) {
            if (name(file).equals("build.gradle") || name(file).equals("build.gradle.kts")) {
                Path lock = file.resolveSibling("gradle.lockfile");
                if (!Files.isRegularFile(root.resolve(lock))) {
                    return "Falta " + lock + ": sem ele as dependências do Gradle não são analisadas. "
                            + "Ative o dependency locking e rode 'gradle dependencies --write-locks'.";
                }
            }
        }
        return null;
    }

    /** O Trivy só enxerga pacotes npm, Yarn ou pnpm quando há lockfile. */
    private static String missingNodeLock(Path root, List<Path> files) {
        for (Path file : files) {
            if (!name(file).equals("package.json")) {
                continue;
            }
            JsonNode manifest = Reports.read(root.resolve(file)).orElse(null);
            if (manifest == null) {
                return "Não foi possível ler " + file + ".";
            }
            if (!manifest.path("dependencies").isEmpty() && !lockedAt(root, file.getParent())) {
                return "Falta o lockfile de " + file.toString().replace(java.io.File.separatorChar, '/') + ": sem ele as dependências não são analisadas.";
            }
        }
        return null;
    }

    /** Lockfile na própria pasta ou na raiz de um workspace acima dela. */
    private static boolean lockedAt(Path root, Path folder) {
        Path current = folder == null ? Path.of("") : folder;
        boolean own = true;
        while (current != null) {
            Path absolute = root.resolve(current);
            boolean locked = NODE_LOCKS.stream().anyMatch(lock -> Files.isRegularFile(absolute.resolve(lock)));
            boolean workspace = Files.isRegularFile(absolute.resolve("pnpm-workspace.yaml"))
                    || Reports.read(absolute.resolve("package.json")).map(node -> node.has("workspaces")).orElse(false);
            if (locked && (own || workspace)) {
                return true;
            }
            own = false;
            current = current.toString().isEmpty() ? null
                    : current.getParent() == null ? Path.of("") : current.getParent();
        }
        return false;
    }

    private static String uncovered(Set<String> declared, JsonNode results) {
        Set<String> resolved = new LinkedHashSet<>();
        Set<String> missing = new LinkedHashSet<>();
        for (JsonNode result : results) {
            if (result.path("Type").asText().equals("pom")) {
                for (JsonNode item : result.path("Packages")) {
                    String name = item.path("Name").asText();
                    if (item.path("Version").asText("").isEmpty()) {
                        missing.add(name);
                    } else {
                        resolved.add(name);
                    }
                }
            }
        }
        declared.stream().filter(name -> !resolved.contains(name)).forEach(missing::add);
        return missing.isEmpty() ? null
                : "Dependências sem versão resolvida, portanto não analisadas: " + String.join(", ", missing);
    }

    private static List<String> suppressions(Path root, List<Path> files) throws IOException {
        List<String> found = new ArrayList<>();
        for (Path file : files) {
            if (!isInfrastructure(name(file)) || Files.size(root.resolve(file)) > 1_000_000) {
                continue;
            }
            List<String> lines = new String(Files.readAllBytes(root.resolve(file)), StandardCharsets.UTF_8).lines().toList();
            for (int i = 0; i < lines.size(); i++) {
                if (SUPPRESSION.matcher(lines.get(i)).find()) {
                    found.add("supressão não aceita " + file.toString().replace('\\', '/') + ":" + (i + 1));
                }
            }
        }
        return found;
    }

    private static boolean isInfrastructure(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("dockerfile") || lower.equals("containerfile") || lower.endsWith(".tf")
                || lower.endsWith(".hcl") || lower.endsWith(".yaml") || lower.endsWith(".yml");
    }

    private static String name(Path file) {
        return file.getFileName().toString();
    }
}
