package dev.codecheckkit.gate.exceptions;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Finding;
import dev.codecheckkit.gate.core.Status;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Exceções registradas em {@code .codecheck/excecoes.json}: um achado conhecido, com dono, motivo, mitigação e
 * validade. O gate as aplica sobre os achados; arquivos de ignorar das ferramentas continuam sem efeito.
 */
public final class Waivers {

    /** Verificações cujos achados podem receber exceção. */
    private static final Set<String> ELIGIBLE = Set.of("gitleaks", "semgrep", "trivy", "padroes", "consultas");
    private static final long MAX_DAYS = 366;

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    public record Waiver(String check, String rule, String file, String owner, String reason, String mitigation,
            LocalDate validUntil) {

        boolean matches(String check, Finding finding) {
            return this.check.equals(check) && rule.equals(finding.rule()) && file.equals(finding.file());
        }

        String key() {
            return check + " " + rule + " " + file;
        }
    }

    /** O resultado depois das exceções, e avisos para o fim do resumo. */
    public record Applied(List<CheckResult> results, List<String> notes) {}

    private record FileModel(List<Item> excecoes) {}

    private record Item(String verificacao, String regra, String arquivo, String responsavel, String motivo,
            String mitigacao, String validade) {}

    private final List<Waiver> waivers;

    private Waivers(List<Waiver> waivers) {
        this.waivers = waivers;
    }

    public static Waivers none() {
        return new Waivers(List.of());
    }

    public List<Waiver> all() {
        return waivers;
    }

    /** Vazio quando o projeto não tem o arquivo. */
    public static Waivers load(Path projectDir, LocalDate today) {
        Path file = projectDir.resolve(".codecheck").resolve("excecoes.json");
        if (Files.notExists(file)) {
            return none();
        }
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8), today);
        } catch (IOException e) {
            throw new ConfigException("excecoes.json: não foi possível ler (" + e.getMessage() + ").", e);
        }
    }

    public static Waivers parse(String json, LocalDate today) {
        FileModel model;
        try {
            model = JSON.readValue(json, FileModel.class);
        } catch (UnrecognizedPropertyException e) {
            throw new ConfigException("excecoes.json: chave desconhecida '" + e.getPropertyName() + "'.", e);
        } catch (IOException e) {
            throw new ConfigException("excecoes.json: não foi possível ler (" + e.getMessage() + ").", e);
        }
        if (model == null || model.excecoes() == null) {
            throw new ConfigException("excecoes.json: o arquivo precisa ter a lista 'excecoes'.");
        }
        List<Waiver> waivers = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        for (Item item : model.excecoes()) {
            if (item == null) {
                throw new ConfigException("excecoes.json: item vazio em 'excecoes'.");
            }
            Waiver waiver = new Waiver(required(item.verificacao(), "verificacao", item), required(item.regra(), "regra", item),
                    required(item.arquivo(), "arquivo", item), required(item.responsavel(), "responsavel", item),
                    required(item.motivo(), "motivo", item), required(item.mitigacao(), "mitigacao", item),
                    date(required(item.validade(), "validade", item), today));
            if (!ELIGIBLE.contains(waiver.check())) {
                throw new ConfigException("excecoes.json: exceção não vale para '" + waiver.check()
                        + "'. Aceitas: gitleaks, semgrep, trivy, padroes e consultas.");
            }
            if (!keys.add(waiver.key())) {
                throw new ConfigException("excecoes.json: exceção repetida: " + waiver.key() + ".");
            }
            waivers.add(waiver);
        }
        return new Waivers(List.copyOf(waivers));
    }

    private static String required(String value, String key, Item item) {
        if (value == null || value.isBlank()) {
            throw new ConfigException("excecoes.json: informe '" + key + "' em toda exceção (" + describe(item) + ").");
        }
        return value.strip();
    }

    private static String describe(Item item) {
        return item.verificacao() + " " + item.regra() + " " + item.arquivo();
    }

    private static LocalDate date(String value, LocalDate today) {
        LocalDate date;
        try {
            date = LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ConfigException("excecoes.json: validade '" + value + "' não é uma data AAAA-MM-DD.", e);
        }
        if (ChronoUnit.DAYS.between(today, date) > MAX_DAYS) {
            throw new ConfigException("excecoes.json: validade " + value + " passa de um ano. Exceção precisa vencer.");
        }
        return date;
    }

    /** Libera os achados com exceção válida, mantém os demais e mostra no resumo tudo o que foi liberado. */
    public Applied apply(List<CheckResult> results, LocalDate today) {
        Set<Waiver> used = new LinkedHashSet<>();
        List<CheckResult> applied = new ArrayList<>();
        for (CheckResult result : results) {
            applied.add(result.status() == Status.FOUND && !result.findings().isEmpty() ? apply(result, today, used) : result);
        }
        List<String> notes = new ArrayList<>();
        for (Waiver waiver : waivers) {
            boolean ran = results.stream().anyMatch(result -> result.id().equals(waiver.check())
                    && (result.status() == Status.PASSED || result.status() == Status.FOUND));
            if (ran && !used.contains(waiver)) {
                notes.add("Exceção sem achado correspondente, pode ser removida: " + waiver.key() + " ("
                        + waiver.owner() + ", até " + waiver.validUntil() + ")");
            }
        }
        return new Applied(List.copyOf(applied), List.copyOf(notes));
    }

    private CheckResult apply(CheckResult result, LocalDate today, Set<Waiver> used) {
        List<String> evidence = new ArrayList<>(result.evidence());
        List<Finding> remaining = new ArrayList<>();
        List<String> details = new ArrayList<>();
        // Evidência bloqueante que não é um achado estruturado (por exemplo, supressão não aceita) continua barrando.
        long structured = result.findings().stream().filter(Finding::blocking).count();
        long stillBlocking = Math.max(0, result.evidence().size() - result.warnings() - structured);
        for (Finding finding : result.findings()) {
            Waiver valid = find(result.id(), finding, today, false);
            if (valid != null) {
                evidence.remove(finding.message());
                used.add(valid);
                details.add("Exceção aplicada: " + valid.key() + " — " + valid.owner() + ", até " + valid.validUntil()
                        + ". Motivo: " + valid.reason() + ". Mitigação: " + valid.mitigation());
                continue;
            }
            remaining.add(finding);
            if (finding.blocking()) {
                stillBlocking++;
            }
            Waiver expired = find(result.id(), finding, today, true);
            if (expired != null) {
                used.add(expired);
                evidence.add("exceção vencida em " + expired.validUntil() + " (" + expired.owner() + "): "
                        + expired.key());
            }
        }
        String detail = result.detail();
        if (!details.isEmpty()) {
            detail = (detail.isEmpty() ? "" : detail + "\n") + String.join("\n", details);
        }
        boolean blocking = stillBlocking > 0;
        Status status = evidence.isEmpty() ? Status.PASSED : Status.FOUND;
        return new CheckResult(result.id(), status, blocking, Math.min(result.warnings(), evidence.size()), evidence,
                detail, remaining);
    }

    private Waiver find(String check, Finding finding, LocalDate today, boolean expired) {
        for (Waiver waiver : waivers) {
            if (waiver.matches(check, finding) && waiver.validUntil().isBefore(today) == expired) {
                return waiver;
            }
        }
        return null;
    }
}
