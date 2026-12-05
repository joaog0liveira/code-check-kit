package dev.codecheckkit.gate.tests;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Qual comando roda os testes e onde está o executável. */
final class TestCommand {

    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    private TestCommand() {}

    static List<String> of(Path project, List<String> configured) {
        List<String> command = new ArrayList<>(configured.isEmpty() ? standard(project) : configured);
        if (!command.isEmpty()) {
            command.set(0, executable(project, command.getFirst()));
        }
        return command;
    }

    private static List<String> standard(Path project) {
        if (Files.exists(project.resolve("pom.xml"))) {
            return List.of(Files.exists(project.resolve("mvnw")) ? "mvnw" : "mvn", "-B", "verify");
        }
        if (Files.exists(project.resolve("build.gradle")) || Files.exists(project.resolve("build.gradle.kts"))) {
            return List.of(Files.exists(project.resolve("gradlew")) ? "gradlew" : "gradle", "test", "--rerun-tasks",
                    "--no-daemon");
        }
        return List.of();
    }

    /** O wrapper do projeto tem prioridade. No Windows é preciso achar o .cmd ou .bat, que o Java não procura. */
    private static String executable(Path project, String name) {
        List<String> names = WINDOWS ? List.of(name + ".cmd", name + ".bat", name + ".exe", name) : List.of(name);
        List<Path> folders = new ArrayList<>();
        folders.add(project);
        if (WINDOWS) {
            for (String folder : System.getenv().getOrDefault("Path", System.getenv().getOrDefault("PATH", ""))
                    .split(Pattern.quote(File.pathSeparator))) {
                if (!folder.isBlank() && !folder.contains("\"")) {
                    folders.add(Path.of(folder));
                }
            }
        }
        for (Path folder : folders) {
            for (String candidate : names) {
                Path file = folder.resolve(candidate);
                if (Files.isRegularFile(file)) {
                    return file.toAbsolutePath().toString();
                }
            }
        }
        return name;
    }
}
