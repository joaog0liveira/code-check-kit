package dev.codecheckkit.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvidenceWriterTest {

    @TempDir
    Path out;

    private Map<String, String> environment() {
        return Map.of("CODECHECK_OUT", out.toString());
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> files = Files.list(out)) {
            return files.toList();
        }
    }

    @Test
    void semVariavelNaoGrava() {
        assertThat(EvidenceWriter.fromEnvironment(Map.of(), "padroes")).isEmpty();
    }

    @Test
    void gravacoesConcorrentesGeramLinhasValidas() throws IOException {
        EvidenceWriter writer = EvidenceWriter.fromEnvironment(environment(), "consultas").orElseThrow();
        IntStream.range(0, 200).parallel().forEach(i -> writer.append(Map.of("requisicao", "GET /" + i, "total", i)));
        List<Path> files = files();
        assertThat(files).hasSize(1);
        assertThat(files.getFirst().getFileName().toString()).startsWith("consultas-").endsWith(".jsonl");
        List<String> lines = Files.readAllLines(files.getFirst());
        assertThat(lines).hasSize(200);
        List<Integer> totals = new ArrayList<>();
        for (String line : lines) {
            totals.add(new ObjectMapper().readTree(line).path("total").asInt());
        }
        assertThat(totals).doesNotHaveDuplicates();
    }

    @Test
    void cadaEscritorTemSeuArquivo() throws IOException {
        EvidenceWriter.fromEnvironment(environment(), "padroes").orElseThrow().append(Map.of("regra", "a"));
        EvidenceWriter.fromEnvironment(environment(), "padroes").orElseThrow().append(Map.of("regra", "b"));
        assertThat(files()).hasSize(2);
    }
}
