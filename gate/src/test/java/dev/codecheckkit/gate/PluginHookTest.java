package dev.codecheckkit.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PluginHookTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path project;

    @Test
    void oPluginDeclaraOHookNoFormatoDaDocumentacao() throws IOException {
        JsonNode manifest = JSON.readTree(ROOT.resolve(".claude-plugin/plugin.json").toFile());
        assertThat(manifest.path("hooks").asText()).isEqualTo("./plugin/hooks/hooks.json");
        JsonNode group = JSON.readTree(ROOT.resolve("plugin/hooks/hooks.json").toFile())
                .path("hooks").path("PreToolUse").path(0);
        assertThat(group.path("matcher").asText()).isEqualTo("Edit|Write|MultiEdit|NotebookEdit");
        JsonNode handler = group.path("hooks").path(0);
        assertThat(handler.path("type").asText()).isEqualTo("command");
        assertThat(handler.path("command").asText()).isEqualTo("java");
        assertThat(handler.path("args").path(0).asText()).isEqualTo("${CLAUDE_PLUGIN_ROOT}/plugin/hooks/ProtectPolicy.java");
        assertThat(Files.exists(ROOT.resolve("plugin/hooks/ProtectPolicy.java"))).isTrue();
    }

    /** Roda o hook de verdade, como o Claude Code o chama: o código-fonte, o JSON na entrada padrão. */
    private String run(String input) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process = new ProcessBuilder(java.toString(), ROOT.resolve("plugin/hooks/ProtectPolicy.java").toString())
                .redirectErrorStream(false).start();
        process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().close();
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        assertThat(process.exitValue()).isZero();
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private String edit(String tool, String key, String path) {
        return "{\"hook_event_name\":\"PreToolUse\",\"cwd\":" + JSON.valueToTree(project.toString()) + ",\"tool_name\":\""
                + tool + "\",\"tool_input\":{" + JSON.valueToTree(key) + ":" + JSON.valueToTree(path)
                + ",\"content\":\"\\\"file_path\\\": \\\"src/Main.java\\\"\"}}";
    }

    private void assertAsks(String output) throws IOException {
        JsonNode decision = JSON.readTree(output).path("hookSpecificOutput");
        assertThat(decision.path("hookEventName").asText()).isEqualTo("PreToolUse");
        assertThat(decision.path("permissionDecision").asText()).isEqualTo("ask");
        assertThat(decision.path("permissionDecisionReason").asText()).contains("code-check-kit");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ".codecheck/config.json", ".codecheck/excecoes.json", ".codecheck/regras.md", ".codecheck/memoria.md",
            ".codecheck/semgrep/sem-exit.yaml", ".codecheck/frozen/x.json", ".github/workflows/ci.yml",
            "api/.semgrepignore", ".gitleaksignore", ".trivyignore", ".git/hooks/pre-commit",
            "src/../.codecheck/regras.md", "./.codecheck/./config.json", ".CODECHECK/Config.JSON",
            ".GitHub/Workflows/ci.yml", ".codecheck"})
    void editarAPoliticaPedeConfirmacao(String relative) throws Exception {
        assertAsks(run(edit("Edit", "file_path", project.resolve(relative).toString())));
    }

    @Test
    void ferramentasEFormasDeCaminhoDiferentes() throws Exception {
        assertAsks(run(edit("NotebookEdit", "notebook_path", project.resolve(".codecheck/regras.md").toString())));
        assertAsks(run(edit("Write", "file_path", ".codecheck/config.json")));
        assertAsks(run(edit("MultiEdit", "file_path", project.toString() + "/src/../.codecheck/memoria.md")));
    }

    @Test
    void caminhoComBarraInvertidaDoWindows() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        assertAsks(run(edit("Edit", "file_path", project.toString().replace('/', '\\') + "\\.codecheck\\config.json")));
        assertAsks(run(edit("Edit", "file_path", project.toString().toUpperCase() + "\\.CODECHECK\\CONFIG.JSON")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"src/Main.java", ".codecheck/out/summary.md", "docs/codecheck.md", "codecheck/config.json",
            "a/.codecheck.md", ".github/CODEOWNERS", ".github/workflows-notes/x.md"})
    void outrosArquivosPassamSemPerguntar(String relative) throws Exception {
        assertThat(run(edit("Edit", "file_path", project.resolve(relative).toString()))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"api/.codecheck/excecoes.json", "api/.github/workflows/ci.yml", "a/b/.git/hooks/pre-commit",
            "api/.gitleaksignore"})
    void projetoEmSubpastaDaPastaAbertaTambemEProtegido(String relative) throws Exception {
        assertAsks(run(edit("Edit", "file_path", project.resolve(relative).toString())));
    }

    @Test
    void arquivoForaDaPastaAbertaTambemEProtegido(@TempDir Path elsewhere) throws Exception {
        assertAsks(run(edit("Edit", "file_path", elsewhere.resolve(".codecheck/config.json").toString())));
        assertThat(run(edit("Edit", "file_path", elsewhere.resolve("src/Main.java").toString()))).isEmpty();
    }

    @Test
    void textoDeDentroDoConteudoNaoEnganaOHook() throws Exception {
        // O "content" cita file_path de outro arquivo, mas o caminho real é o da política.
        assertAsks(run(edit("Write", "file_path", project.resolve(".codecheck/config.json").toString())));
        assertThat(run(edit("Write", "file_path", project.resolve("src/Main.java").toString()))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[]", "null", "{\"tool_input\":1}", "{\"tool_input\":{}}", "{\"tool_input\":{\"file_path\":\"\"}}",
            "{\"tool_input\":{\"file_path\":\"a\"}}", "não é json", "{\"tool_input\":{\"file_path\":\"x\"}} lixo"})
    void entradaIlegivelPedeConfirmacao(String input) throws Exception {
        assertAsks(run(input));
    }
}
