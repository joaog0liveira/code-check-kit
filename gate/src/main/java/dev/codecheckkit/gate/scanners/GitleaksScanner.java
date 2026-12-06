package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Finding;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.process.DockerCommand;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Segredos no histórico do Git e nos arquivos que ainda não foram commitados. */
public class GitleaksScanner implements Scanner {

    private static final String ID = "gitleaks";
    private static final int LEAKS = 10;
    private static final Pattern ERROR_LINE = Pattern.compile("(?m)(^|\\s)(ERR|FTL)\\s.*$");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean runsIn(Mode mode) {
        return true;
    }

    @Override
    public CheckResult run(ScanContext context) throws IOException {
        GitRepo repo = new GitRepo(context.projectDir(), context.runner());
        if (!repo.isRepository()) {
            return CheckResult.notRun(ID, "A pasta não é a raiz de um repositório Git.");
        }
        if (repo.isLinkedWorktree()) {
            return CheckResult.notRun(ID, "Pasta de worktree ou submódulo: rode no repositório principal.");
        }
        boolean staged = context.mode() == Mode.STAGED;
        if (!staged && repo.isShallow()) {
            return CheckResult.notRun(ID,
                    "Clone raso: o histórico não está completo. No GitHub Actions use 'fetch-depth: 0'.");
        }
        Path ignoreFile = context.projectDir().resolve(".gitleaksignore");
        if (Files.exists(ignoreFile, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(ignoreFile, LinkOption.NOFOLLOW_LINKS)) {
            return CheckResult.notRun(ID, ".gitleaksignore é um link ou não é um arquivo comum: remova-o.");
        }
        List<String> inner = staged ? List.of() : repo.innerRepositories();
        if (!inner.isEmpty()) {
            return CheckResult.notRun(ID, "Submódulos ou repositórios dentro do projeto não são analisados: "
                    + String.join(", ", inner));
        }
        List<String> evidence = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        if (staged) {
            // Pre-commit: só o que está preparado para entrar no commit.
            String failure = scan(context, context.projectDir(), "git", "gitleaks-preparados.json", evidence, findings, true);
            if (failure != null) {
                return CheckResult.notRun(ID, "Arquivos preparados: " + failure);
            }
            return evidence.isEmpty() ? CheckResult.passed(ID, 0) : CheckResult.found(ID, true, 0, evidence, findings);
        }
        if (repo.hasCommits()) {
            String failure = scan(context, context.projectDir(), "git", "gitleaks-historico.json", evidence, findings, false);
            if (failure != null) {
                return CheckResult.notRun(ID, "Histórico: " + failure);
            }
        }
        List<Path> pending = repo.uncommittedFiles();
        if (!pending.isEmpty()) {
            Path copy = Files.createTempDirectory("codecheck-pendentes-");
            try {
                for (Path file : pending) {
                    Path target = copy.resolve(file);
                    Files.createDirectories(target.getParent());
                    Files.copy(context.projectDir().resolve(file), target, StandardCopyOption.REPLACE_EXISTING);
                }
                String failure = scan(context, copy, "dir", "gitleaks-arquivos.json", evidence, findings, false);
                if (failure != null) {
                    return CheckResult.notRun(ID, "Arquivos não commitados: " + failure);
                }
            } finally {
                delete(copy);
            }
        }
        return evidence.isEmpty() ? CheckResult.passed(ID, 0) : CheckResult.found(ID, true, 0, evidence, findings);
    }

    /** Acrescenta as evidências; devolve o motivo quando a execução não é confiável. */
    private String scan(ScanContext context, Path source, String command, String reportName, List<String> evidence,
            List<Finding> structured, boolean staged)
            throws IOException {
        Path report = context.outDir().resolve(reportName);
        Files.deleteIfExists(report);
        Path rules = context.rulesDir().resolve("gitleaks");
        DockerCommand docker = DockerCommand.image(context.images().gitleaks())
                .readOnly(source, "/src")
                .writable(context.outDir(), "/out")
                .readOnly(rules, "/rules");
        // O Gitleaks lê o .gitleaksignore da pasta analisada mesmo com outro caminho informado: cobre com um vazio.
        if (Files.exists(source.resolve(".gitleaksignore"))) {
            docker.readOnly(rules.resolve("sem-ignorados"), "/src/.gitleaksignore");
        }
        List<String> arguments = new ArrayList<>(List.of(command, "--redact", "--ignore-gitleaks-allow",
                "--no-banner", "--no-color", "--exit-code", String.valueOf(LEAKS), "--config", "/rules/gitleaks.toml",
                "--gitleaks-ignore-path", "/rules/sem-ignorados",
                "--report-format", "json", "--report-path", "/out/" + reportName));
        if (staged) {
            arguments.add("--staged");
        } else if (command.equals("git")) {
            // Sem --text, um .gitattributes com "-diff" ou "binary" tira o conteúdo do histórico analisado.
            arguments.add("--log-opts=--all --full-history --text");
        }
        arguments.add("/src");
        ProcessOutcome outcome = context.runner().run(docker
                .env("GIT_CONFIG_COUNT", "1")
                .env("GIT_CONFIG_KEY_0", "safe.directory")
                .env("GIT_CONFIG_VALUE_0", "*")
                .args(arguments.toArray(String[]::new))
                .build(), Duration.ofMinutes(10));
        if (outcome.timedOut()) {
            return "tempo esgotado.";
        }
        if (ERROR_LINE.matcher(outcome.stderr()).find() || (outcome.exitCode() != 0 && outcome.exitCode() != LEAKS)) {
            return "o Gitleaks terminou com erro (saída " + outcome.exitCode() + "). " + Tail.of(outcome.stderr());
        }
        JsonNode findings = Reports.read(report).filter(JsonNode::isArray).orElse(null);
        if (findings == null) {
            return "relatório ausente ou ilegível.";
        }
        if ((outcome.exitCode() == LEAKS) == findings.isEmpty()) {
            return "saída " + outcome.exitCode() + " não combina com o relatório.";
        }
        for (JsonNode finding : findings) {
            String commit = finding.path("Commit").asText("");
            String line = finding.path("RuleID").asText("regra") + " "
                    + Reports.relative(finding.path("File").asText("?")) + ":" + finding.path("StartLine").asInt()
                    + (commit.length() >= 7 ? " (commit " + commit.substring(0, 7) + ")" : "");
            evidence.add(line);
            structured.add(new Finding(finding.path("RuleID").asText("regra"),
                    Reports.relative(finding.path("File").asText("?")), finding.path("StartLine").asInt(), true, line));
        }
        return null;
    }

    private static void delete(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
