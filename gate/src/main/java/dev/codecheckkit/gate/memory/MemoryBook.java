package dev.codecheckkit.gate.memory;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.rules.BusinessRule;
import dev.codecheckkit.gate.rules.Disguise;
import dev.codecheckkit.gate.rules.RuleBook;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A memória do projeto, em {@code .codecheck/memoria.md}. A leitura é estrita, como a das regras de negócio: uma
 * lição que não possa ser lida é erro, para nunca ser ignorada em silêncio.
 */
public final class MemoryBook {

    private static final Pattern HEADING = Pattern.compile("## +(M-\\d+) *[—–-] *(\\S.*)");
    private static final Pattern LOOKS_LIKE_LESSON = Pattern.compile("\\s*#{1,6}\\s*M-\\d+.*");
    private static final Pattern ITEM = Pattern.compile("\\s*- *(\\p{L}+) *:(.*)");
    private static final Pattern RULE = Pattern.compile("R-\\d+");
    private static final Pattern PATTERN = Pattern.compile("padrao +([a-z0-9]+(?:-[a-z0-9]+)*)");
    private static final Set<String> KEYS = Set.of("tipo", "situacao", "origem", "evidencia", "virou");
    private static final Set<String> ALWAYS = Set.of("situacao", "virou");
    private static final Set<String> TYPES = Set.of("contexto", "decisao", "defeito", "falso-alarme");
    private static final Set<String> ORIGINS = Set.of("codigo", "documentacao", "pessoa", "gate");

    private MemoryBook() {}

    /** Vazio quando o projeto não tem o arquivo. */
    public static Optional<List<Lesson>> read(Path projectDir) {
        Path file = projectDir.resolve(".codecheck").resolve("memoria.md");
        if (Files.notExists(file)) {
            return Optional.empty();
        }
        List<String> lines;
        try {
            lines = Files.readString(file, StandardCharsets.UTF_8).replace("﻿", "").lines().toList();
        } catch (CharacterCodingException e) {
            throw new ConfigException("memoria.md: salve o arquivo em UTF-8.", e);
        } catch (IOException e) {
            throw new ConfigException("memoria.md: não foi possível ler (" + e.getMessage() + ").", e);
        }
        List<Lesson> lessons = parse(lines);
        checkRules(projectDir, lessons);
        return Optional.of(lessons);
    }

    /** Lição aprovada que cita uma regra de negócio só vale se a regra existe. */
    private static void checkRules(Path projectDir, List<Lesson> lessons) {
        Set<String> cited = new LinkedHashSet<>();
        lessons.stream().filter(lesson -> lesson.approved() && lesson.rule() != null).forEach(l -> cited.add(l.rule()));
        if (cited.isEmpty()) {
            return;
        }
        Set<String> existing = new LinkedHashSet<>();
        RuleBook.read(projectDir).ifPresent(rules -> rules.stream().map(BusinessRule::id).forEach(existing::add));
        for (String rule : cited) {
            if (!existing.contains(rule)) {
                throw new ConfigException("memoria.md: a lição aprovada cita " + rule
                        + ", que não existe em regras.md.");
            }
        }
    }

    /** As lições de um texto, sem conferir as regras de negócio citadas. */
    public static List<Lesson> parseText(String content) {
        return parse(content.replace("\uFEFF", "").lines().toList());
    }

    private static List<Lesson> parse(List<String> lines) {
        List<Lesson> lessons = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Draft current = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            Matcher heading = HEADING.matcher(line.stripTrailing());
            if (heading.matches()) {
                if (current != null) {
                    lessons.add(current.build());
                }
                if (!ids.add(heading.group(1))) {
                    throw new ConfigException("memoria.md: identificador repetido " + heading.group(1) + ".");
                }
                current = new Draft(heading.group(1), heading.group(2).strip());
            } else if (LOOKS_LIKE_LESSON.matcher(line).matches() || line.startsWith("## ")
                    || Disguise.heading(line, index + 1 < lines.size() ? lines.get(index + 1) : "", "M")) {
                throw new ConfigException("memoria.md: título fora do formato '## M-001 — descrição': " + line.strip());
            } else if (current != null) {
                current.read(line);
            } else if (looksLikeItem(line)) {
                throw new ConfigException("memoria.md: item antes do primeiro título '## M-001 — descrição': "
                        + line.strip());
            }
        }
        if (current != null) {
            lessons.add(current.build());
        }
        return List.copyOf(lessons);
    }

    /** Um item solto, antes de qualquer título, seria ignorado em silêncio. */
    private static boolean looksLikeItem(String line) {
        Matcher item = ITEM.matcher(line);
        return item.matches() && KEYS.contains(Disguise.plain(item.group(1))) || Disguise.item(line, KEYS, ALWAYS);
    }

    /** Uma lição enquanto é lida: primeiro o bloco de itens, depois a explicação livre. */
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
            String key = matches ? Disguise.plain(item.group(1)) : "";
            if (explaining) {
                if (KEYS.contains(key) || Disguise.item(line, KEYS, ALWAYS)) {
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
            } else if (Disguise.item(line, KEYS, ALWAYS)) {
                throw error("item fora do formato '- chave: valor': " + line.strip());
            } else if (!items.isEmpty()) {
                throw error("deixe uma linha em branco antes da explicação: " + line.strip());
            } else {
                explaining = true;
            }
        }

        private Lesson build() {
            String type = required("tipo");
            if (!TYPES.contains(Disguise.plain(type))) {
                throw error("tipo '" + type + "' não é contexto, decisao, defeito nem falso-alarme");
            }
            boolean approved = switch (Disguise.plain(required("situacao"))) {
                case "aprovada" -> true;
                case "proposta" -> false;
                default -> throw error("situacao '" + items.get("situacao") + "' não é 'proposta' nem 'aprovada'");
            };
            String origin = items.get("origem");
            if (origin != null && !ORIGINS.contains(Disguise.plain(origin))) {
                throw error("origem desconhecida '" + origin + "'");
            }
            String becomes = items.getOrDefault("virou", "nada").strip();
            String pattern = null;
            String rule = null;
            if (RULE.matcher(becomes).matches()) {
                rule = becomes;
            } else if (PATTERN.matcher(becomes).matches()) {
                pattern = becomes.substring("padrao".length()).strip();
            } else if (!Disguise.plain(becomes).equals("nada")) {
                throw error("virou '" + becomes + "' não é 'nada', 'R-001' nem 'padrao nome-da-regra'");
            }
            return new Lesson(id, title, Disguise.plain(type), approved, pattern, rule);
        }

        private String required(String key) {
            String value = items.get(key);
            if (value == null) {
                throw error("falta o item '" + key + "'");
            }
            return value;
        }

        private ConfigException error(String problem) {
            return new ConfigException("memoria.md, " + id + ": " + problem + ".");
        }
    }
}
