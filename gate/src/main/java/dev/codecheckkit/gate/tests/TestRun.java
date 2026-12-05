package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Os testes do projeto, executados uma única vez por análise, e o que eles gravaram. */
public class TestRun {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** {@code failure} preenchido significa que não há resultado confiável. */
    record Execution(String failure, int exitCode) {}

    private ScanContext executedFor;
    private Execution execution;

    Execution execute(ScanContext context) {
        if (executedFor != context) {
            execution = run(context);
            executedFor = context;
        }
        return execution;
    }

    /** As linhas de todos os arquivos de evidência com o prefixo. Linha ilegível é erro. */
    static List<JsonNode> evidence(ScanContext context, String prefix) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(context.outDir(), prefix + "-*.jsonl")) {
            for (Path file : files) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        lines.add(JSON.readTree(line));
                    }
                }
            }
        }
        return lines;
    }

    private static Execution run(ScanContext context) {
        List<String> command = TestCommand.of(context.projectDir(), context.config().testCommand());
        if (command.isEmpty()) {
            return new Execution("Não há pom.xml nem build.gradle: informe 'testes.comando' no config.json.", -1);
        }
        try {
            ProcessOutcome outcome = context.runner().run(command, Duration.ofMinutes(30), context.projectDir(),
                    Map.of("CODECHECK_OUT", context.outDir().toString(), "CODECHECK_CONGELAR", "0"));
            Files.writeString(context.outDir().resolve("testes.log"), outcome.stdout() + outcome.stderr(),
                    StandardCharsets.UTF_8);
            return outcome.timedOut()
                    ? new Execution("Os testes passaram de 30 minutos e foram interrompidos.", -1)
                    : new Execution(null, outcome.exitCode());
        } catch (IOException e) {
            return new Execution("Não foi possível executar os testes: " + e.getMessage(), -1);
        }
    }
}
