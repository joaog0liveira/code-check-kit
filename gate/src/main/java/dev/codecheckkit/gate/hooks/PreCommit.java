package dev.codecheckkit.gate.hooks;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/** O hook de pre-commit do kit: procura segredos no que está preparado para o commit. */
public final class PreCommit {

    private static final String MARKER = "# code-check-kit";
    private static final Pattern SAFE_PATH = Pattern.compile("[^\"$`\\\\\\p{Cntrl}]+");

    private PreCommit() {}

    /** Devolve a mensagem de sucesso; erro de configuração quando já existe um hook de outra origem. */
    public static String install(Path project, Path jar, CommandRunner runner) throws IOException {
        if (!new GitRepo(project, runner).isRepository()) {
            throw new ConfigException("A pasta não é a raiz de um repositório Git: " + project);
        }
        String program = jar.toString().replace('\\', '/');
        if (!program.endsWith(".jar") || !SAFE_PATH.matcher(program).matches()) {
            throw new ConfigException("Instale o hook a partir de um codecheck.jar em um caminho sem aspas, cifrão "
                    + "ou crase: " + program);
        }
        ProcessOutcome where = runner.run(List.of("git", "-C", project.toString(), "rev-parse", "--git-path", "hooks"),
                Duration.ofMinutes(1));
        if (where.exitCode() != 0) {
            throw new IOException("git rev-parse falhou: " + where.stderr().strip());
        }
        Path folder = project.resolve(where.stdout().strip());
        Path hook = folder.resolve("pre-commit");
        String command = "java -jar \"" + program + "\" check --modo preparados";
        if (Files.exists(hook) && !Files.readString(hook, StandardCharsets.UTF_8).contains(MARKER)) {
            throw new ConfigException("Já existe um pre-commit em " + hook + " e não foi alterado. Acrescente esta "
                    + "linha ao final dele, antes de qualquer 'exit':\n" + command + " || exit 1");
        }
        Files.createDirectories(folder);
        Files.writeString(hook, "#!/bin/sh\n" + MARKER + " (reinstale com 'hook instalar'; não edite)\n"
                + command + "\nstatus=$?\nif [ $status -ne 0 ]; then\n"
                + "  echo \"code-check-kit: commit barrado (saída $status). Se o Docker estiver desligado, ligue-o. "
                + "Para pular só desta vez: git commit --no-verify.\" >&2\nfi\nexit $status\n", StandardCharsets.UTF_8);
        hook.toFile().setExecutable(true);
        return "Hook instalado em " + hook + ". A cada commit, o kit procura segredos no que foi preparado.";
    }
}
