package dev.codecheckkit.gate.exceptions;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Finding;
import dev.codecheckkit.gate.core.Status;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WaiversTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    @TempDir
    Path project;

    private static String waiver(String check, String rule, String file, String until) {
        return "{\"verificacao\":\"" + check + "\",\"regra\":\"" + rule + "\",\"arquivo\":\"" + file
                + "\",\"responsavel\":\"maria\",\"motivo\":\"não usada\",\"mitigacao\":\"remover\",\"validade\":\""
                + until + "\"}";
    }

    private static Waivers waivers(String... items) {
        return Waivers.parse("{\"excecoes\":[" + String.join(",", items) + "]}", TODAY);
    }

    private static Finding finding(String rule, String file) {
        return new Finding(rule, file, 3, true, rule + " " + file + ":3");
    }

    private static CheckResult found(String check, int warnings, List<String> evidence, Finding... findings) {
        return new CheckResult(check, Status.FOUND, true, warnings, evidence, "", List.of(findings));
    }

    @Test
    void semArquivoNaoHaExcecoes() {
        assertThat(Waivers.load(project, TODAY).all()).isEmpty();
    }

    @Test
    void leOArquivoDoProjeto() throws IOException {
        write(project, ".codecheck/excecoes.json", "{\"excecoes\":[" + waiver("trivy", "CVE-1", "pom.xml", "2027-03-01") + "]}");
        assertThat(Waivers.load(project, TODAY).all()).containsExactly(new Waivers.Waiver("trivy", "CVE-1", "pom.xml",
                "maria", "não usada", "remover", LocalDate.of(2027, 3, 1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"excecoes\":null}", "[]", "{\"excecoes\":[null]}", "{\"excecoes\":[],\"outra\":1}", "",
            "{\"excecoes\":[{\"verificacao\":\"trivy\"}]}"})
    void arquivoInvalidoEErro(String json) {
        assertThatThrownBy(() -> Waivers.parse(json, TODAY)).isInstanceOf(ConfigException.class)
                .hasMessageContaining("excecoes.json");
    }

    @ParameterizedTest
    @ValueSource(strings = {"testes", "regras", "gitleak", "", "TRIVY"})
    void verificacaoSemDireitoAExcecaoEErro(String check) {
        assertThatThrownBy(() -> waivers(waiver(check, "r", "a", "2027-01-01"))).isInstanceOf(ConfigException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amanhã", "2027-13-01", "01/03/2027", "2028-12-06", "2027-12-08", ""})
    void validadeInvalidaOuLongaDemaisEErro(String until) {
        assertThatThrownBy(() -> waivers(waiver("trivy", "r", "a", until))).isInstanceOf(ConfigException.class)
                .hasMessageContaining("validade");
    }

    @Test
    void validadeDeUmAnoExatoEAceita() {
        assertThat(waivers(waiver("trivy", "r", "a", "2027-12-07")).all()).hasSize(1);
    }

    @Test
    void campoEmBrancoOuExcecaoRepetidaEErro() {
        assertThatThrownBy(() -> waivers("{\"verificacao\":\"trivy\",\"regra\":\" \",\"arquivo\":\"a\","
                + "\"responsavel\":\"m\",\"motivo\":\"x\",\"mitigacao\":\"y\",\"validade\":\"2027-01-01\"}"))
                .isInstanceOf(ConfigException.class).hasMessageContaining("regra");
        assertThatThrownBy(() -> waivers(waiver("trivy", "r", "a", "2027-01-01"), waiver("trivy", "r", "a", "2027-02-01")))
                .isInstanceOf(ConfigException.class).hasMessageContaining("repetida");
    }

    @Test
    void excecaoValidaLiberaEAparecePorExtenso() {
        CheckResult result = found("trivy", 0, List.of("CVE-1 pom.xml:3"), finding("CVE-1", "pom.xml"));
        Waivers.Applied applied = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")).apply(List.of(result), TODAY);
        CheckResult after = applied.results().getFirst();
        assertThat(after.status()).isEqualTo(Status.PASSED);
        assertThat(after.blocking()).isFalse();
        assertThat(after.evidence()).isEmpty();
        assertThat(after.detail()).contains("Exceção aplicada: trivy CVE-1 pom.xml", "maria", "2027-03-01", "não usada", "remover");
        assertThat(applied.notes()).isEmpty();
    }

    @Test
    void soLiberaOMesmoAchadoNoMesmoArquivo() {
        CheckResult result = found("trivy", 0, List.of("CVE-1 a.xml:3", "CVE-1 b.xml:3", "CVE-2 a.xml:3"),
                finding("CVE-1", "a.xml"), finding("CVE-1", "b.xml"), finding("CVE-2", "a.xml"));
        CheckResult after = waivers(waiver("trivy", "CVE-1", "a.xml", "2027-03-01")).apply(List.of(result), TODAY)
                .results().getFirst();
        assertThat(after.status()).isEqualTo(Status.FOUND);
        assertThat(after.blocking()).isTrue();
        assertThat(after.evidence()).containsExactly("CVE-1 b.xml:3", "CVE-2 a.xml:3");
    }

    @Test
    void naoValeParaOutraVerificacao() {
        CheckResult result = found("semgrep", 0, List.of("CVE-1 pom.xml:3"), finding("CVE-1", "pom.xml"));
        Waivers.Applied applied = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")).apply(List.of(result), TODAY);
        assertThat(applied.results().getFirst().blocking()).isTrue();
    }

    @Test
    void excecaoVencidaContinuaBarrandoEDizQuemEraODono() {
        CheckResult result = found("trivy", 0, List.of("CVE-1 pom.xml:3"), finding("CVE-1", "pom.xml"));
        CheckResult after = waivers(waiver("trivy", "CVE-1", "pom.xml", "2026-12-05")).apply(List.of(result), TODAY)
                .results().getFirst();
        assertThat(after.blocking()).isTrue();
        assertThat(after.evidence()).containsExactly("CVE-1 pom.xml:3",
                "exceção vencida em 2026-12-05 (maria): trivy CVE-1 pom.xml");
        assertThat(after.detail()).doesNotContain("Exceção aplicada");
    }

    @Test
    void validadeDeHojeAindaVale() {
        CheckResult result = found("trivy", 0, List.of("CVE-1 pom.xml:3"), finding("CVE-1", "pom.xml"));
        assertThat(waivers(waiver("trivy", "CVE-1", "pom.xml", "2026-12-06")).apply(List.of(result), TODAY)
                .results().getFirst().blocking()).isFalse();
    }

    @Test
    void avisosEEvidenciaSemAchadoEstruturadoFicam() {
        CheckResult result = found("trivy", 1, List.of("CVE-1 pom.xml:3", "supressão não aceita Dockerfile:2",
                "dependência não analisada: x"), finding("CVE-1", "pom.xml"));
        CheckResult after = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")).apply(List.of(result), TODAY)
                .results().getFirst();
        assertThat(after.blocking()).as("a supressão não aceita continua barrando").isTrue();
        assertThat(after.evidence()).containsExactly("supressão não aceita Dockerfile:2", "dependência não analisada: x");
        assertThat(after.warnings()).isEqualTo(1);
    }

    @Test
    void soAvisosRestantesNaoBarram() {
        CheckResult result = found("trivy", 1, List.of("CVE-1 pom.xml:3", "dependência não analisada: x"),
                finding("CVE-1", "pom.xml"));
        CheckResult after = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")).apply(List.of(result), TODAY)
                .results().getFirst();
        assertThat(after.status()).isEqualTo(Status.FOUND);
        assertThat(after.blocking()).isFalse();
    }

    @Test
    void naoRodouNuncaRecebeExcecao() {
        CheckResult notRun = CheckResult.notRun("trivy", "Tempo esgotado.");
        Waivers.Applied applied = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")).apply(List.of(notRun), TODAY);
        assertThat(applied.results()).containsExactly(notRun);
        assertThat(applied.notes()).isEmpty();
    }

    @Test
    void excecaoSemAchadoViraAvisoMasSoSeAVerificacaoRodou() {
        Waivers waivers = waivers(waiver("trivy", "CVE-1", "pom.xml", "2027-03-01"));
        assertThat(waivers.apply(List.of(CheckResult.passed("trivy", 0)), TODAY).notes()).containsExactly(
                "Exceção sem achado correspondente, pode ser removida: trivy CVE-1 pom.xml (maria, até 2027-03-01)");
        assertThat(waivers.apply(List.of(CheckResult.notApplicable("trivy", "x")), TODAY).notes()).isEmpty();
    }
}
