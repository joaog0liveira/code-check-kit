package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Código que ficou fora da análise de padrões, para que "passou" não seja lido como "tudo foi visto". */
final class UncoveredLanguages {

    private static final Map<String, String> LANGUAGES = Map.ofEntries(
            Map.entry("cs", "C#"), Map.entry("cshtml", "C#"), Map.entry("razor", "C#"), Map.entry("fs", "F#"),
            Map.entry("vb", "Visual Basic"), Map.entry("js", "JavaScript"), Map.entry("jsx", "JavaScript"),
            Map.entry("mjs", "JavaScript"), Map.entry("cjs", "JavaScript"), Map.entry("ts", "TypeScript"),
            Map.entry("tsx", "TypeScript"), Map.entry("vue", "Vue"), Map.entry("svelte", "Svelte"),
            Map.entry("py", "Python"), Map.entry("go", "Go"), Map.entry("rs", "Rust"), Map.entry("rb", "Ruby"),
            Map.entry("php", "PHP"), Map.entry("java", "Java"), Map.entry("kt", "Kotlin"),
            Map.entry("scala", "Scala"), Map.entry("swift", "Swift"), Map.entry("dart", "Dart"),
            Map.entry("ex", "Elixir"), Map.entry("exs", "Elixir"), Map.entry("c", "C/C++"), Map.entry("h", "C/C++"),
            Map.entry("cpp", "C/C++"), Map.entry("hpp", "C/C++"), Map.entry("cc", "C/C++"));

    private UncoveredLanguages() {}

    static List<String> list(List<Path> files, JsonNode scanned) {
        Set<String> seen = new HashSet<>();
        scanned.forEach(path -> seen.add(Reports.relative(path.asText())));
        Map<String, Integer> unseen = new TreeMap<>();
        for (Path file : files) {
            String path = file.toString().replace('\\', '/');
            int dot = path.lastIndexOf('.');
            String language = dot < 0 ? null : LANGUAGES.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (language != null && !seen.contains(path)) {
                unseen.merge(language, 1, Integer::sum);
            }
        }
        return unseen.entrySet().stream()
                .map(entry -> "código não analisado, o kit não tem regras para " + entry.getKey() + ": "
                        + entry.getValue() + " arquivo(s)")
                .toList();
    }
}
