package dev.codecheckkit.gate.policy;

import dev.codecheckkit.gate.config.Config;
import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.exceptions.Waivers;
import dev.codecheckkit.gate.git.GitRepo;
import dev.codecheckkit.gate.process.CommandRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * De onde vêm a configuração e as exceções. No CI de um pull request elas vêm da branch base, para que a própria
 * mudança não possa afrouxá-las.
 */
public final class PolicySource {

    /** {@code notes} vão para o fim do resumo. */
    public record Policy(Config config, Waivers waivers, List<String> notes) {}

    private PolicySource() {}

    public static Policy local(Path project, LocalDate today) {
        return new Policy(Config.load(project), Waivers.load(project, today), List.of());
    }

    public static Policy fromBase(Path project, CommandRunner runner, String ref, LocalDate today) throws IOException {
        GitRepo repo = new GitRepo(project, runner);
        if (!repo.isRepository() || !repo.resolves(ref)) {
            throw new ConfigException("A base '" + ref + "' não existe neste clone. No GitHub Actions use "
                    + "'fetch-depth: 0' e o nome completo, como origin/main.");
        }
        List<String> notes = new ArrayList<>();
        if (repo.listTracked(ref, ".codecheck").isEmpty()) {
            notes.add("A base " + ref + " não tem .codecheck (primeira adoção do kit): valeu a política do próprio "
                    + "pull request.");
            return new Policy(Config.load(project), Waivers.load(project, today), List.copyOf(notes));
        }
        Config config = fromBase(repo, ref, ".codecheck/config.json", Config::parse).orElseGet(Config::defaults);
        Waivers waivers = fromBase(repo, ref, ".codecheck/excecoes.json", text -> Waivers.parse(text, today))
                .orElseGet(Waivers::none);
        notes.add("Configuração e exceções lidas da base " + ref + "; as do pull request não valem.");
        List<String> changes = Changes.since(project, repo, ref);
        if (!changes.isEmpty()) {
            notes.add("Mudanças na política desde " + ref + " (revise antes de aprovar):\n- "
                    + String.join("\n- ", changes));
        }
        return new Policy(config, waivers, List.copyOf(notes));
    }

    private static <T> java.util.Optional<T> fromBase(GitRepo repo, String ref, String path, Function<String, T> parser)
            throws IOException {
        return repo.show(ref, path).map(text -> {
            try {
                return parser.apply(text);
            } catch (ConfigException e) {
                throw new ConfigException("Política da base " + ref + ": " + e.getMessage(), e);
            }
        });
    }
}
