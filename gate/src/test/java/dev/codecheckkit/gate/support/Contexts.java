package dev.codecheckkit.gate.support;

import dev.codecheckkit.gate.config.Config;
import dev.codecheckkit.gate.config.Images;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.process.CommandRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Contexts {

    /** Pasta de regras do repositório, vista a partir do módulo gate. */
    public static final Path RULES = Path.of("..", "rules").toAbsolutePath().normalize();

    private Contexts() {}

    public static ScanContext of(Path project, CommandRunner runner) throws IOException {
        return of(project, runner, Mode.FULL);
    }

    public static ScanContext of(Path project, CommandRunner runner, Mode mode) throws IOException {
        Path out = Files.createDirectories(project.resolve(".codecheck").resolve("out"));
        Files.writeString(out.resolve(".gitignore"), "*\n");
        return new ScanContext(project, out, RULES, mode, Images.load(), runner, Config.load(project));
    }
}
