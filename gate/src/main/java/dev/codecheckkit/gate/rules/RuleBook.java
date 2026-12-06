package dev.codecheckkit.gate.rules;

import dev.codecheckkit.gate.config.ConfigException;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * As regras de negócio em {@code .codecheck/regras.md}. A leitura é estrita: algo que pareça uma regra ou um item
 * e não possa ser lido é erro, para uma regra confirmada nunca ser ignorada em silêncio.
 */
public final class RuleBook {

    private static final Pattern HEADING = Pattern.compile("## +(R-\\d+) *[—–-] *(\\S.*)");
    private static final Pattern LOOKS_LIKE_RULE = Pattern.compile("\\s*#{1,6}\\s*R-\\d+.*");
    private static final Pattern ITEM = Pattern.compile("\\s*- *(\\p{L}+) *:(.*)");
    private static final Pattern TEST = Pattern.compile("[\\p{L}\\p{N}_.$]+#[\\p{L}\\p{N}_$]+");
    private static final Pattern TEST_ENTRY = Pattern.compile("\\s*(?:\"([^\"]*)\"\\s*|([^,\"]*))(,|$)");
    // Escritas que um leitor vê como título ou item, mas que não estão no formato: nunca podem ser ignoradas.
    private static final Pattern DECORATION =
            Pattern.compile("^(?:[\\s\\p{Z}\\u200B\\u200C\\u200D\\uFEFF>*_+#＃-]|\\d+[.)])+");
    private static final Pattern RULE_START = Pattern.compile("(?i)R-\\d+.*");
    private static final Pattern RULE_TITLE = Pattern.compile("(?i)R-\\d+[\\s\\p{Z}]*[—–:-].*");
    private static final Pattern UNDERLINE = Pattern.compile("\\s*(-{3,}|=+)\\s*");
    private static final Pattern DISGUISED_ITEM = Pattern.compile(
            "^[\\s\\p{Z}\\u200B\\uFEFF>]*((?:[-*+•]|\\d+[.)])[\\s\\p{Z}\\u200B]*)?([*_\u0060]*)(\\p{L}+)[*_\u0060]*[\\s\\p{Z}]*:.*");
    private static final Set<String> KEYS = Set.of("situacao", "origem", "evidencia", "teste");
    private static final Set<String> ORIGINS = Set.of("codigo", "documentacao", "pessoa");

    private RuleBook() {}

    /** Vazio quando o projeto não tem o arquivo. */
    public static Optional<List<BusinessRule>> read(Path projectDir) {
        Path file = projectDir.resolve(".codecheck").resolve("regras.md");
        if (Files.notExists(file)) {
            return Optional.empty();
        }
        List<String> lines;
        try {
            lines = Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "").lines().toList();
        } catch (CharacterCodingException e) {
            throw new ConfigException("regras.md: salve o arquivo em UTF-8.", e);
        } catch (IOException e) {
            throw new ConfigException("regras.md: não foi possível ler (" + e.getMessage() + ").", e);
        }
        return Optional.of(parse(lines));
    }

    private static List<BusinessRule> parse(List<String> lines) {
        List<BusinessRule> rules = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Draft current = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            Matcher heading = HEADING.matcher(line.stripTrailing());
            if (heading.matches()) {
                if (current != null) {
                    rules.add(current.build());
                }
                if (!ids.add(heading.group(1))) {
                    throw new ConfigException("regras.md: identificador repetido " + heading.group(1) + ".");
                }
                current = new Draft(heading.group(1), heading.group(2).strip());
            } else if (LOOKS_LIKE_RULE.matcher(line).matches() || line.startsWith("## ")
                    || disguisedHeading(line, index + 1 < lines.size() ? lines.get(index + 1) : "")) {
                throw new ConfigException("regras.md: título fora do formato '## R-001 — descrição': " + line.strip());
            } else if (current != null) {
                current.read(line);
            }
        }
        if (current != null) {
            rules.add(current.build());
        }
        return List.copyOf(rules);
    }

    private static boolean disguisedHeading(String line, String next) {
        String bare = DECORATION.matcher(line).replaceFirst("");
        return RULE_START.matcher(bare).matches() && (bare.length() < line.length()
                || RULE_TITLE.matcher(bare).matches() || UNDERLINE.matcher(next).matches());
    }

    /** Um item de regra escrito de um jeito que a leitura estrita não pega. */
    private static boolean disguisedItem(String line) {
        Matcher item = DISGUISED_ITEM.matcher(line);
        if (!item.matches()) {
            return false;
        }
        String key = plain(item.group(3));
        boolean decorated = item.group(1) != null || !item.group(2).isEmpty();
        return key.equals("teste") || key.equals("situacao") || decorated && KEYS.contains(key);
    }

    private static String plain(String text) {
        return Normalizer.normalize(text.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    /** Uma regra enquanto é lida: primeiro o bloco de itens, depois a explicação livre. */
    private static final class Draft {

        private final String id;
        private final String title;
        private final Map<String, String> items = new HashMap<>();
        private boolean explaining;

        private Draft(String id, String title) {
            this.id = id;
            this.title = title;
        }

        private void read(String line) {
            Matcher item = ITEM.matcher(line);
            boolean matches = item.matches();
            String key = matches ? plain(item.group(1)) : "";
            if (explaining) {
                if (KEYS.contains(key) || disguisedItem(line)) {
                    throw error("o item '" + line.strip() + "' precisa ficar junto dos outros, logo abaixo do título, "
                            + "no formato '- chave: valor'");
                }
            } else if (matches) {
                if (!KEYS.contains(key)) {
                    throw error("item desconhecido '" + item.group(1) + "'");
                }
                if (items.put(key, item.group(2).strip()) != null) {
                    throw error("item repetido '" + key + "'");
                }
            } else if (line.isBlank()) {
                explaining = !items.isEmpty();
            } else if (disguisedItem(line)) {
                throw error("item fora do formato '- chave: valor': " + line.strip());
            } else if (!items.isEmpty()) {
                throw error("deixe uma linha em branco antes da explicação: " + line.strip());
            } else {
                explaining = true;
            }
        }

        private BusinessRule build() {
            String status = items.get("situacao");
            if (status == null) {
                throw error("falta o item 'situacao'");
            }
            boolean confirmed = switch (plain(status)) {
                case "confirmada" -> true;
                case "rascunho" -> false;
                default -> throw error("situacao '" + status + "' não é 'rascunho' nem 'confirmada'");
            };
            String origin = items.get("origem");
            if (origin != null && !ORIGINS.contains(plain(origin))) {
                throw error("origem desconhecida '" + origin + "'");
            }
            return new BusinessRule(id, title, confirmed,
                    items.containsKey("teste") ? tests(items.get("teste")) : List.of());
        }

        /** Lista separada por vírgulas; entre aspas, vírgulas e espaços fazem parte do nome. */
        private List<TestRef> tests(String value) {
            List<TestRef> tests = new ArrayList<>();
            Matcher entry = TEST_ENTRY.matcher(value);
            int next = 0;
            while (true) {
                if (!entry.find(next) || entry.start() != next) {
                    throw invalidTest(value.substring(next));
                }
                String quoted = entry.group(1);
                String text = quoted != null ? quoted : entry.group(2).strip();
                int mark = text.indexOf('#');
                if (quoted == null && !TEST.matcher(text).matches()
                        || mark < 0 || text.substring(0, mark).isBlank() || text.substring(mark + 1).isBlank()) {
                    throw invalidTest(text);
                }
                tests.add(new TestRef(text.substring(0, mark), text.substring(mark + 1), quoted != null));
                if (entry.group(3).isEmpty()) {
                    return tests;
                }
                next = entry.end();
            }
        }

        private ConfigException invalidTest(String test) {
            return error("teste '" + test.strip() + "' não está no formato Classe#metodo nem \"arquivo#nome do teste\"");
        }

        private ConfigException error(String problem) {
            return new ConfigException("regras.md, " + id + ": " + problem + ".");
        }
    }
}
