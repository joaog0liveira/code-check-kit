package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Exige as bibliotecas do kit instaladas no repositório Maven local: rode "mvnw install" antes. */
class JavaAcceptanceIT {

    private static final String BOOT_3 = "3.5.16";
    private static final String BOOT_4 = "4.2.0";
    private static final String APP = "src/main/java/exemplo/loja/";
    private static final String TESTS = "src/test/java/exemplo/loja/";

    @TempDir
    Path temp;

    private record Run(int exit, String output) {}

    private Path shop(String boot) throws IOException {
        Path project = Repos.init(temp.resolve("loja"));
        Fixtures.copy("java/loja", project);
        replace(project, "pom.xml", "@BOOT@", boot);
        Path settings = temp.resolve("settings.xml");
        Files.writeString(settings, "<settings/>\n");
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Path wrapper = Path.of("..", windows ? "mvnw.cmd" : "mvnw").toAbsolutePath().normalize();
        write(project, ".codecheck/config.json", """
                { "testes": { "comando": ["%s", "-B", "-ntp", "-s", "%s", "verify"] },
                  "naoSeAplica": [ { "verificacao": "trivy", "motivo": "coberto em outro teste" },
                   { "verificacao": "regras", "motivo": "coberto nos testes de regras" } ] }
                """.formatted(slashes(wrapper), slashes(settings)));
        return project;
    }

    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }

    private static void replace(Path project, String file, String from, String to) throws IOException {
        String text = Files.readString(project.resolve(file));
        assertThat(text).contains(from);
        Files.writeString(project.resolve(file), text.replace(from, to));
    }

    private Run check(Path project) throws IOException, InterruptedException {
        commitAll(project);
        Path log = temp.resolve("saida.txt");
        Process process = new ProcessBuilder(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-jar", Path.of("target", "codecheck.jar").toAbsolutePath().toString(),
                "check", "--projeto", project.toString()))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertThat(process.waitFor(20, TimeUnit.MINUTES)).isTrue();
        String output = Files.readString(log, StandardCharsets.UTF_8);
        Path build = project.resolve(".codecheck/out/testes.log");
        if (Files.exists(build)) {
            String text = new String(Files.readAllBytes(build), StandardCharsets.UTF_8);
            output += text.substring(Math.max(0, text.length() - 4000));
        }
        return new Run(process.exitValue(), output);
    }

    @ParameterizedTest
    @ValueSource(strings = {BOOT_3, BOOT_4})
    void projetoCorretoPassa(String boot) throws Exception {
        Run run = check(shop(boot));
        assertThat(run.exit()).as(run.output()).isZero();
        assertThat(run.output()).contains("## testes: passou", "## padroes: passou", "## consultas: passou");
    }

    @ParameterizedTest
    @ValueSource(strings = {BOOT_3, BOOT_4})
    void nMaisUmBarraSemMostrarValores(String boot) throws Exception {
        Path project = shop(boot);
        replace(project, APP + "PedidoService.java", "pedidos.comItens()", "pedidos.findAll()");
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("## consultas: achou", "GET /pedidos: mesma consulta 10 vezes", "pedido_id=?");
    }

    @Test
    void endpointSemAutorizacaoBarra() throws Exception {
        Path project = shop(BOOT_3);
        replace(project, APP + "PedidoController.java", "@PreAuthorize(\"hasRole('ADMIN')\")", "");
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("endpoint-sem-autorizacao", "PedidoController.reprocessar");
    }

    @Test
    void semClasseDeArquiteturaNaoRodou() throws Exception {
        Path project = shop(BOOT_3);
        Files.delete(project.resolve(TESTS + "ArquiteturaTest.java"));
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(2);
        assertThat(run.output()).contains("## padroes: não rodou");
    }

    @Test
    void semRequisicaoNosTestesNaoRodou() throws Exception {
        Path project = shop(BOOT_3);
        Files.delete(project.resolve(TESTS + "PedidosHttpTest.java"));
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(2);
        assertThat(run.output()).contains("## consultas: não rodou");
    }

    private Path shopWithRules() throws IOException {
        Path project = shop(BOOT_3);
        Fixtures.copy("java/regras", project);
        // Com as regras valendo: sai a linha que as declara como não aplicáveis.
        Path config = project.resolve(".codecheck/config.json");
        String text = Files.readString(config);
        String without = text.replaceFirst(",[^{}]*[{][^{}]*regras[^{}]*[}]", "");
        assertThat(without).isNotEqualTo(text).doesNotContain("regras");
        Files.writeString(config, without);
        return project;
    }

    @Test
    void regraConfirmadaComTesteQuePassaLibera() throws Exception {
        Run run = check(shopWithRules());
        assertThat(run.exit()).as(run.output()).isZero();
        assertThat(run.output()).contains("## regras: passou", "1 regra confirmada provada");
    }

    @Test
    void regraQuebradaBarra() throws Exception {
        Path project = shopWithRules();
        replace(project, APP + "Precos.java", "CANETA_EM_CENTAVOS * quantidade;", "valorEnviadoPeloCliente;");
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("R-001", "PrecosTest#totalVemDoCatalogo falhou");
    }

    @Test
    void testeDaRegraApagadoBarra() throws Exception {
        Path project = shopWithRules();
        Files.delete(project.resolve(TESTS + "PrecosTest.java"));
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("PrecosTest#totalVemDoCatalogo não rodou");
    }

    @Test
    void arquivoDeRegrasMalformadoSaiComTres() throws Exception {
        Path project = shopWithRules();
        replace(project, ".codecheck/regras.md", "confirmada", "confimada");
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(3);
        assertThat(run.output()).contains("R-001");
    }

    @Test
    void comMockMvcOLimiteDoTesteVale() throws Exception {
        Path project = shop(BOOT_3);
        Fixtures.copy("java/mockmvc-boot3", project);
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("(limite 0)");
    }
}
