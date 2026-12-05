package dev.codecheckkit.gate.support;

import dev.codecheckkit.gate.process.ProcessOutcome;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Repositórios Git temporários e segredos fictícios gerados na hora. */
public final class Repos {

    private Repos() {}

    public static Path init(Path dir) throws IOException {
        Files.createDirectories(dir);
        git(dir, "init", "-q");
        return dir;
    }

    public static void write(Path dir, String file, String content) throws IOException {
        Path target = dir.resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
    }

    public static void commitAll(Path dir) throws IOException {
        git(dir, "add", "-A");
        git(dir, "commit", "-q", "--no-verify", "-m", "teste");
    }

    public static String git(Path dir, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString(),
                "-c", "user.name=teste", "-c", "user.email=teste@exemplo.invalid", "-c", "commit.gpgsign=false",
                "-c", "core.autocrlf=false"));
        command.addAll(List.of(args));
        ProcessOutcome outcome = new SystemCommandRunner().run(command, Duration.ofMinutes(1));
        if (outcome.exitCode() != 0) {
            throw new IOException("git " + String.join(" ", args) + ": " + outcome.stderr());
        }
        return outcome.stdout();
    }

    public static String fakeToken() {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        SecureRandom random = new SecureRandom();
        StringBuilder token = new StringBuilder("gh").append("p_");
        for (int i = 0; i < 36; i++) {
            token.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return token.toString();
    }
}
