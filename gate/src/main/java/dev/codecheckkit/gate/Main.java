package dev.codecheckkit.gate;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.hooks.PreCommit;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.scanners.GitleaksScanner;
import dev.codecheckkit.gate.scanners.SemgrepScanner;
import dev.codecheckkit.gate.scanners.TrivyScanner;
import dev.codecheckkit.gate.tests.ArchitectureScanner;
import dev.codecheckkit.gate.tests.ProjectTestsScanner;
import dev.codecheckkit.gate.tests.QueryScanner;
import dev.codecheckkit.gate.tests.RulesScanner;
import dev.codecheckkit.gate.tests.TestRun;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class Main {

    private static final String USAGE = "Uso: java -jar codecheck.jar check [--modo rapido|completo] [--projeto <pasta>] [--base <ref>]\n       java -jar codecheck.jar hook instalar [--projeto <pasta>]";

    private static final String HOOK_USAGE = "Uso: java -jar codecheck.jar hook instalar [--projeto <pasta>]";

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    private static int hook(String[] args, PrintStream out) throws IOException {
        if (args.length != 2 && args.length != 4 || !args[1].equals("instalar")
                || args.length == 4 && !args[2].equals("--projeto")) {
            throw new ConfigException(HOOK_USAGE);
        }
        Path project = (args.length == 4 ? Path.of(args[3]) : Path.of("")).toAbsolutePath().normalize();
        Path jar;
        try {
            jar = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (java.net.URISyntaxException | RuntimeException e) {
            throw new ConfigException("Não foi possível descobrir onde está o codecheck.jar.", e);
        }
        out.println(PreCommit.install(project, jar, new SystemCommandRunner()));
        return GateDecision.OK;
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            if (args.length > 0 && args[0].equals("hook")) {
                return hook(args, out);
            }
            if (args.length == 0 || !args[0].equals("check")) {
                throw new ConfigException(USAGE);
            }
            Mode mode = Mode.FULL;
            Path project = Path.of("");
            String base = null;
            for (int i = 1; i < args.length; i += 2) {
                if (i + 1 >= args.length) {
                    throw new ConfigException("Falta o valor de " + args[i] + ". " + USAGE);
                }
                switch (args[i]) {
                    case "--modo" -> mode = Mode.parse(args[i + 1]);
                    case "--projeto" -> project = Path.of(args[i + 1]);
                    case "--base" -> base = args[i + 1];
                    default -> throw new ConfigException("Opção desconhecida: " + args[i] + ". " + USAGE);
                }
            }
            project = project.toAbsolutePath().normalize();
            if (!Files.isDirectory(project)) {
                throw new ConfigException("A pasta do projeto não existe: " + project);
            }
            TestRun tests = new TestRun();
            Gate gate = new Gate(List.of(new GitleaksScanner(), new SemgrepScanner(), new TrivyScanner(),
                    new ProjectTestsScanner(tests), new ArchitectureScanner(tests), new QueryScanner(tests), new RulesScanner(tests)),
                    new SystemCommandRunner());
            GateDecision decision = gate.check(project, mode, base);
            out.println(Files.readString(project.resolve(".codecheck/out/summary.md"), StandardCharsets.UTF_8));
            return decision.exitCode();
        } catch (ConfigException e) {
            err.println(e.getMessage());
            return GateDecision.CONFIG_ERROR;
        } catch (IOException | RuntimeException e) {
            // Falha do próprio gate: nada pode ser dado como verificado.
            err.println("O gate não conseguiu terminar: " + e.getMessage());
            return GateDecision.BLOCKED_NOT_RUN;
        }
    }
}
