package dev.codecheckkit.gate.git;

import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Consultas ao Git da máquina sobre o projeto analisado. */
public class GitRepo {

    private final Path dir;
    private final CommandRunner runner;

    public GitRepo(Path dir, CommandRunner runner) {
        this.dir = dir;
        this.runner = runner;
    }

    public boolean isRepository() {
        return Files.exists(dir.resolve(".git"));
    }

    /** Worktree ou submódulo: o histórico fica fora da pasta que o contêiner enxerga. */
    public boolean isLinkedWorktree() {
        return Files.isRegularFile(dir.resolve(".git"));
    }

    public boolean isShallow() throws IOException {
        return require("rev-parse", "--is-shallow-repository").strip().equals("true");
    }

    public boolean hasCommits() throws IOException {
        return git("rev-parse", "--verify", "-q", "HEAD").exitCode() == 0;
    }

    public String head() throws IOException {
        ProcessOutcome outcome = git("rev-parse", "--verify", "-q", "HEAD");
        return outcome.exitCode() == 0 ? outcome.stdout().strip() : "sem commits";
    }

    /** Arquivos novos, alterados ou preparados que ainda não estão em um commit. Ignorados pelo Git ficam fora. */
    public List<Path> uncommittedFiles() throws IOException {
        Set<String> names = new LinkedHashSet<>();
        if (hasCommits()) {
            names.addAll(list("diff", "--name-only", "-z", "--no-renames", "HEAD"));
            names.addAll(list("ls-files", "-z", "--others", "--exclude-standard"));
        } else {
            names.addAll(list("ls-files", "-z", "--cached", "--others", "--exclude-standard"));
        }
        return existing(names);
    }

    /** Todos os arquivos versionados ou novos que o Git não ignora. */
    public List<Path> projectFiles() throws IOException {
        return existing(new LinkedHashSet<>(list("ls-files", "-z", "--cached", "--others", "--exclude-standard")));
    }

    /** Submódulos e repositórios aninhados: o Git os lista como uma entrada só, sem os arquivos de dentro. */
    public List<String> innerRepositories() throws IOException {
        List<String> found = new ArrayList<>();
        for (String entry : list("ls-files", "--stage", "-z")) {
            if (entry.startsWith("160000 ")) {
                found.add(entry.substring(entry.indexOf('\t') + 1));
            }
        }
        list("ls-files", "-z", "--others", "--exclude-standard").stream()
                .filter(name -> name.endsWith("/")).forEach(found::add);
        return found;
    }

    private List<Path> existing(Set<String> names) {
        List<Path> files = new ArrayList<>();
        for (String name : names) {
            if (Files.isRegularFile(dir.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
                files.add(Path.of(name));
            }
        }
        return files;
    }

    private List<String> list(String... args) throws IOException {
        return List.of(require(args).split("\0")).stream().filter(name -> !name.isEmpty()).toList();
    }

    private String require(String... args) throws IOException {
        ProcessOutcome outcome = git(args);
        if (outcome.exitCode() != 0) {
            throw new IOException("git " + args[0] + " falhou: " + outcome.stderr().strip());
        }
        return outcome.stdout();
    }

    private ProcessOutcome git(String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString()));
        command.addAll(List.of(args));
        return runner.run(command, Duration.ofMinutes(2));
    }
}
