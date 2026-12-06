package dev.codecheckkit.gate;

import dev.codecheckkit.gate.config.Config;
import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.config.Images;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.memory.Lesson;
import dev.codecheckkit.gate.memory.MemoryBook;
import dev.codecheckkit.gate.report.SummaryWriter;
import dev.codecheckkit.gate.rules.RuleBook;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class Gate {

    private final List<Scanner> scanners;
    private final CommandRunner runner;

    public Gate(List<Scanner> scanners, CommandRunner runner) {
        this.scanners = scanners;
        this.runner = runner;
    }

    public GateDecision check(Path projectDir, Mode mode) throws IOException {
        Path project = projectDir.toAbsolutePath().normalize();
        Path codecheck = project.resolve(".codecheck");
        requirePlainFolder(codecheck);
        requirePlainFolder(codecheck.resolve("out"));
        Config config = Config.load(project);
        if (mode == Mode.FULL && !config.notApplicable().containsKey("regras")) {
            RuleBook.read(project); // Arquivo de regras malformado é erro de configuração, antes de qualquer análise.
        }
        List<String> notes = MemoryBook.read(project).map(Gate::pending).orElse(List.of());
        Images images = Images.load();
        Path out = project.resolve(".codecheck").resolve("out");
        Directories.delete(out);
        Files.createDirectories(out);
        Files.writeString(out.resolve(".gitignore"), "*\n");

        List<CheckResult> results = new ArrayList<>();
        try (RulesBundle rules = RulesBundle.extract()) {
            ScanContext context = new ScanContext(project, out, rules.directory(), mode, images, runner, config);
            for (Scanner scanner : scanners) {
                if (!scanner.runsIn(mode)) {
                    continue;
                }
                String exemption = config.notApplicable().get(scanner.id());
                results.add(exemption != null ? CheckResult.notApplicable(scanner.id(), exemption) : run(scanner, context));
            }
        }
        GateDecision decision = GateDecision.of(results);
        Files.writeString(out.resolve("summary.md"),
                SummaryWriter.render(decision, mode, commit(project), ZonedDateTime.now(), images, notes),
                StandardCharsets.UTF_8);
        return decision;
    }

    /** Lições propostas que a pessoa ainda não revisou. */
    private static List<String> pending(List<Lesson> lessons) {
        String ids = lessons.stream().filter(lesson -> !lesson.approved()).map(Lesson::id)
                .collect(Collectors.joining(", "));
        return ids.isEmpty() ? List.of() : List.of("Lições esperando revisão: " + ids);
    }

    /** Um link ou junção aqui faria o gate apagar e escrever em pastas de fora do projeto. */
    private static void requirePlainFolder(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        BasicFileAttributes attributes = Files.readAttributes(folder, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isDirectory() || attributes.isSymbolicLink() || attributes.isOther()) {
            throw new ConfigException(folder + " precisa ser uma pasta comum, não um link.");
        }
    }

    private static CheckResult run(Scanner scanner, ScanContext context) {
        try {
            return scanner.run(context);
        } catch (IOException | RuntimeException e) {
            return CheckResult.notRun(scanner.id(), String.valueOf(e.getMessage()));
        }
    }

    private String commit(Path project) {
        try {
            GitRepo repo = new GitRepo(project, runner);
            return repo.head();
        } catch (IOException e) {
            return "desconhecido";
        }
    }
}
