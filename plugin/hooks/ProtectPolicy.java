import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hook PreToolUse do Code Check Kit: pede confirmação à pessoa antes de o Claude editar os arquivos que decidem o
 * que o gate verifica. Roda direto do código-fonte ({@code java ProtectPolicy.java}), só com o JDK, sem compilar o kit.
 *
 * <p>Não substitui a proteção de branch nem a revisão no CI. Edição por {@code Bash} não passa por aqui, e sem Java
 * o hook não roda. Qualquer entrada que não dê para ler também pede confirmação.
 */
public final class ProtectPolicy {

    private static final Set<String> IGNORE_FILES = Set.of(".gitleaksignore", ".semgrepignore", ".trivyignore");

    private ProtectPolicy() {}

    public static void main(String[] args) throws IOException {
        String input = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        String reason = decide(input, System.getenv("CLAUDE_PROJECT_DIR"));
        if (reason != null) {
            System.out.println("{\"hookSpecificOutput\":{\"hookEventName\":\"PreToolUse\",\"permissionDecision\":\"ask\","
                    + "\"permissionDecisionReason\":\"" + escape(reason) + "\"}}");
        }
    }

    /** O motivo para pedir confirmação, ou nulo quando a edição pode seguir. */
    static String decide(String input, String projectDir) {
        Object parsed;
        try {
            parsed = new Json(input).read();
        } catch (RuntimeException e) {
            return "code-check-kit: não consegui ler o pedido de edição, então peço confirmação por precaução.";
        }
        if (!(parsed instanceof Map<?, ?> event) || !(event.get("tool_input") instanceof Map<?, ?> tool)) {
            return "code-check-kit: não consegui ler o pedido de edição, então peço confirmação por precaução.";
        }
        String path = firstText(tool, "file_path", "notebook_path", "path");
        String cwd = event.get("cwd") instanceof String text ? text : null;
        String root = projectDir != null && !projectDir.isBlank() ? projectDir : cwd;
        if (path == null) {
            return "code-check-kit: não consegui descobrir qual arquivo será editado, então peço confirmação por precaução.";
        }
        boolean absolute = path.startsWith("/") || path.startsWith("\\") || path.matches("(?s)^[A-Za-z]:.*");
        if (!absolute && root == null) {
            return "code-check-kit: não consegui descobrir qual arquivo será editado, então peço confirmação por precaução.";
        }
        List<String> segments = segments(absolute ? path : root + "/" + path);
        if (!isPolicy(segments)) {
            return null;
        }
        return "code-check-kit: esta edição muda a política do projeto (" + String.join("/", segments)
                + "), que decide o que o gate verifica. Confirme só se foi você que pediu.";
    }

    private static String firstText(Map<?, ?> tool, String... keys) {
        for (String key : keys) {
            if (tool.get(key) instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        return null;
    }

    /** Caminho em segmentos, sem {@code .} nem {@code ..}, em minúsculas: o disco pode ignorar maiúsculas. */
    private static List<String> segments(String path) {
        List<String> segments = new ArrayList<>();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
            } else {
                segments.add(part.toLowerCase(Locale.ROOT));
            }
        }
        return segments;
    }

    /** Vale em qualquer profundidade: o projeto pode estar numa subpasta da pasta aberta, ou fora dela. */
    private static boolean isPolicy(List<String> path) {
        if (IGNORE_FILES.contains(path.getLast())) {
            return true;
        }
        for (int i = 0; i < path.size() - 1; i++) {
            String next = path.get(i + 1);
            switch (path.get(i)) {
                case ".codecheck" -> {
                    if (!next.equals("out")) {
                        return true;
                    }
                }
                case ".github" -> {
                    if (next.equals("workflows")) {
                        return true;
                    }
                }
                case ".git" -> {
                    if (next.equals("hooks")) {
                        return true;
                    }
                }
                default -> { }
            }
        }
        return path.getLast().equals(".codecheck");
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                // Só ASCII na saída: o console do Windows não imprime em UTF-8 quando a saída é um pipe.
                default -> out.append(c < 0x20 || c > 0x7e ? String.format("\\u%04x", (int) c) : String.valueOf(c));
            }
        }
        return out.toString();
    }

    /** Leitor mínimo de JSON: o hook só tem o JDK. Qualquer defeito vira exceção. */
    private static final class Json {

        private final String text;
        private int at;

        Json(String text) {
            this.text = text;
        }

        Object read() {
            Object value = value();
            skip();
            if (at != text.length()) {
                throw new IllegalArgumentException("sobra texto");
            }
            return value;
        }

        private Object value() {
            skip();
            if (at >= text.length()) {
                throw new IllegalArgumentException("fim inesperado");
            }
            char c = text.charAt(at);
            if (c == '{') {
                return object();
            }
            if (c == '[') {
                return array();
            }
            if (c == '"') {
                return string();
            }
            for (String word : new String[] {"true", "false", "null"}) {
                if (text.startsWith(word, at)) {
                    at += word.length();
                    return word;
                }
            }
            int start = at;
            while (at < text.length() && "+-0123456789.eE".indexOf(text.charAt(at)) >= 0) {
                at++;
            }
            if (start == at) {
                throw new IllegalArgumentException("valor inválido");
            }
            return text.substring(start, at);
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new java.util.LinkedHashMap<>();
            at++;
            skip();
            if (peek() == '}') {
                at++;
                return map;
            }
            while (true) {
                skip();
                String key = string();
                skip();
                expect(':');
                map.put(key, value());
                skip();
                if (peek() == ',') {
                    at++;
                } else {
                    expect('}');
                    return map;
                }
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            at++;
            skip();
            if (peek() == ']') {
                at++;
                return list;
            }
            while (true) {
                list.add(value());
                skip();
                if (peek() == ',') {
                    at++;
                } else {
                    expect(']');
                    return list;
                }
            }
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (at >= text.length()) {
                    throw new IllegalArgumentException("texto sem fim");
                }
                char c = text.charAt(at++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char escaped = text.charAt(at++);
                switch (escaped) {
                    case '"', '\\', '/' -> out.append(escaped);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                        at += 4;
                    }
                    default -> throw new IllegalArgumentException("escape inválido");
                }
            }
        }

        private char peek() {
            if (at >= text.length()) {
                throw new IllegalArgumentException("fim inesperado");
            }
            return text.charAt(at);
        }

        private void expect(char c) {
            if (peek() != c) {
                throw new IllegalArgumentException("esperava " + c);
            }
            at++;
        }

        private void skip() {
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
        }
    }
}
