package dev.codecheckkit.gate;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Os fluxos do GitHub Actions: o modelo para os projetos e o do próprio kit. Sem YAML de biblioteca: confere o que importa. */
class WorkflowTemplatesTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Pattern USES = Pattern.compile("^\\s*-?\\s*uses:\\s*(\\S+)(.*)$");

    private static List<String> lines(String file) throws IOException {
        return Files.readString(ROOT.resolve(file)).replace("\r\n", "\n").lines().toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"templates/github-workflow.yml", ".github/workflows/kit.yml"})
    void estruturaBasicaSemTabEComPermissaoMinima(String file) throws IOException {
        List<String> lines = lines(file);
        assertThat(lines).noneMatch(line -> line.contains("\t"));
        assertThat(lines).contains("permissions:", "  contents: read");
        assertThat(lines).anyMatch(line -> line.matches("^name: \\S+.*"));
        assertThat(lines).anyMatch(line -> line.equals("on:"));
        assertThat(lines).anyMatch(line -> line.equals("jobs:"));
        assertThat(lines).noneMatch(line -> line.contains("pull_request_target"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"templates/github-workflow.yml", ".github/workflows/kit.yml"})
    void todaActionVemPorShaCompletoComAVersaoEmComentario(String file) throws IOException {
        List<String> uses = lines(file).stream().filter(line -> USES.matcher(line).matches()).toList();
        assertThat(uses).isNotEmpty();
        for (String line : uses) {
            var matcher = USES.matcher(line);
            assertThat(matcher.matches()).isTrue();
            assertThat(matcher.group(1)).matches("[\\w.-]+/[\\w.-]+@[0-9a-f]{40}");
            assertThat(matcher.group(2)).matches("\\s+# v\\d+\\.\\d+\\.\\d+\\s*");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"templates/github-workflow.yml", ".github/workflows/kit.yml"})
    void dadosDoGitHubNuncaEntramDiretoNoScript(String file) throws IOException {
        // Nome de branch e título de PR são texto de quem abre o PR: só chegam ao script por variável de ambiente.
        boolean inRun = false;
        for (String line : lines(file)) {
            String stripped = line.strip();
            if (stripped.startsWith("run:")) {
                inRun = true;
            } else if (stripped.matches("^(- )?(name|uses|env|with|if):.*")) {
                inRun = false;
            }
            if (inRun) {
                assertThat(line).doesNotContain("${{");
            }
        }
    }

    @org.junit.jupiter.api.Test
    void modeloBaixaOKitNumShaFixoEUsaAPoliticaDaBase() throws IOException {
        String text = String.join("\n", lines("templates/github-workflow.yml"));
        assertThat(text).contains("fetch-depth: 0", "java-version: \"21\"", "KIT_SHA: \"@KIT_SHA@\"",
                "--base \"origin/$BASE_BRANCH\"", "BASE_BRANCH: ${{ github.base_ref }}", "GITHUB_STEP_SUMMARY",
                "persist-credentials: false");
        assertThat(text).doesNotContain("@main").doesNotContain("@master");
    }

    @org.junit.jupiter.api.Test
    void mavenWrapperConfereOHashDaDistribuicao() throws IOException {
        assertThat(Files.readString(ROOT.resolve(".mvn/wrapper/maven-wrapper.properties")))
                .containsPattern("distributionSha256Sum=[0-9a-f]{64}");
    }

    @org.junit.jupiter.api.Test
    void osModelosNaoSaemDaPastaCerta() throws IOException {
        try (Stream<Path> found = Files.list(ROOT.resolve(".github/workflows"))) {
            assertThat(found.map(path -> path.getFileName().toString())).containsExactly("kit.yml");
        }
    }
}
