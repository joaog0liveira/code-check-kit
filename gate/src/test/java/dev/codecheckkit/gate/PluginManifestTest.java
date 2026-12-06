package dev.codecheckkit.gate;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PluginManifestTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final List<String> SKILLS = List.of("checar");

    private static JsonNode json(String file) throws IOException {
        return new ObjectMapper().readTree(ROOT.resolve(file).toFile());
    }

    @Test
    void manifestosSaoValidosEBatem() throws IOException {
        JsonNode plugin = json(".claude-plugin/plugin.json");
        JsonNode market = json(".claude-plugin/marketplace.json");
        assertThat(plugin.path("name").asText()).isEqualTo("code-check-kit");
        assertThat(plugin.path("skills").get(0).asText()).isEqualTo("./plugin/skills/");
        assertThat(market.path("name").asText()).isEqualTo("code-check-kit");
        assertThat(market.path("owner").path("name").asText()).isNotBlank();
        assertThat(market.path("plugins")).hasSize(1);
        assertThat(market.path("plugins").get(0).path("name").asText()).isEqualTo("code-check-kit");
        assertThat(market.path("plugins").get(0).path("source").asText()).isEqualTo("./");
    }

    @Test
    void cadaSkillSeIdentifica() throws IOException {
        try (Stream<Path> folders = Files.list(ROOT.resolve("plugin/skills"))) {
            List<Path> found = folders.filter(Files::isDirectory).toList();
            assertThat(found.stream().map(path -> path.getFileName().toString())).containsAll(SKILLS);
            for (Path folder : found) {
                String text = Files.readString(folder.resolve("SKILL.md")).replace("\r\n", "\n");
                assertThat(text).startsWith("---\n");
                String header = text.substring(4, text.indexOf("\n---\n", 4));
                assertThat(header).contains("name: " + folder.getFileName()).containsPattern("description: [^ ].{20,}");
            }
        }
    }
}
