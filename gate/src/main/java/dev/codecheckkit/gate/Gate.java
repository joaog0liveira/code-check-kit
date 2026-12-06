package dev.codecheckkit.gate;

import dev.codecheckkit.gate.config.Config;
import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.config.Images;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.exceptions.Waivers;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.memory.Lesson;
import dev.codecheckkit.gate.memory.MemoryBook;
import dev.codecheckkit.gate.policy.PolicySource;
import dev.codecheckkit.gate.report.SummaryWriter;
import dev.codecheckkit.gate.rules.RuleBook;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class Gate {

    private final List<Scanner> scanners;
    private final CommandRunner runner;
    private final Clock clock;

    public Gate(List<Scanner> scanners, CommandRunner runner) {
        this(scanners, runner, Clock.systemDefaultZone());
    }

    public Gate(List<Scanner> scanners, CommandRunner runner, Clock clock) {
        this.scanners = scanners;
        this.runner = runner;
        this.clock = clock;
    }

    public GateDecision check(Path projectDir, Mode mode) throws IOException {
        return check(projectDir, mode, null);
    }

    /** Com {@code base}, a configuração e as exceções vêm dessa referência do Git, não do projeto. */
    public GateDecision check(Path projectDir, Mode mode, String base) throws IOException {
        Path project = projectDir.toAbsolutePath().normalize();
        Path codecheck = project.resolve(".codecheck");
        requirePlainFolder(codecheck);
        requirePlainFolder(codecheck.resolve("out"));
        LocalDate today = LocalDate.now(clock);
        PolicySource.Policy policy = base == null ? PolicySource.local(project, today)
                : PolicySource.fromBase(project, runner, base, today);
        Config config = policy.config();
        Waivers waivers = policy.waivers();
        if (mode == Mode.FULL && !config.notApplicable().containsKey("regras")) {
            RuleBook.read(project); // Arquivo de regras malformado é erro de configuração, antes de qualquer análise.
        }
        List<String> notes = new ArrayList<>(mode == Mode.STAGED ? List.of()
                : MemoryBook.read(project).map(Gate::pending).orElse(List.of()));
        notes.addAll(policy.notes());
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
        Waivers.Applied applied = waivers.apply(results, today);
        notes.addAll(applied.notes());
        GateDecision decision = GateDecision.of(applied.results());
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
