package dev.codecheckkit.test.queries;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A forma de uma consulta, sem os valores: o que permite reconhecer repetições sem guardar dados.
 * Na dúvida sobre onde um texto termina, a consulta inteira é omitida.
 */
public final class SqlNormalizer {

    static final String UNREADABLE = "<consulta não normalizável>";

    private static final Pattern DOLLAR_TAG = Pattern.compile("\\$([A-Za-z_]\\w*)?\\$");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_]\\w*");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern LIST = Pattern.compile("\\bin \\(\\s*\\?(\\s*,\\s*\\?)*\\s*\\)");
    private static final Set<String> BEFORE_NAME = Set.of("from", "join", "into", "update", "table", "as");

    private SqlNormalizer() {}

    public static String normalize(String sql) {
        String standard = mask(sql, false);
        String result = standard;
        if (sql.indexOf('\\') >= 0) {
            // Cada banco trata a barra invertida de um jeito: só vale se não houver ambiguidade.
            String escaping = mask(sql, true);
            result = standard == null ? escaping
                    : escaping == null || escaping.equals(standard) ? standard : null;
        }
        if (result == null) {
            return UNREADABLE;
        }
        result = SPACE.matcher(result).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
        return LIST.matcher(result).replaceAll("in (?)");
    }

    /** Nulo quando um texto ou comentário não termina. */
    private static String mask(String sql, boolean backslashEscapes) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (sql.startsWith("--", i)) {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? sql.length() : end;
                out.append(' ');
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) {
                    return null;
                }
                i = end + 2;
                out.append(' ');
            } else if (c == '\'') {
                int end = closing(sql, i, '\'', backslashEscapes);
                if (end < 0) {
                    return null;
                }
                dropPrefix(out);
                out.append('?');
                i = end + 1;
            } else if (c == '"' || c == '`') {
                int end = closing(sql, i, c, false);
                if (end < 0) {
                    return null;
                }
                String content = sql.substring(i + 1, end);
                boolean name = c != '"' || IDENTIFIER.matcher(content).matches()
                        && (BEFORE_NAME.contains(lastWord(out)) || sql.startsWith(".", end + 1)
                                || out.toString().endsWith("."));
                out.append(name ? sql.substring(i, end + 1) : "?");
                i = end + 1;
            } else if (c == '$') {
                Matcher tag = DOLLAR_TAG.matcher(sql).region(i, sql.length());
                if (tag.lookingAt()) {
                    int end = sql.indexOf(tag.group(), tag.end());
                    if (end < 0) {
                        return null;
                    }
                    out.append('?');
                    i = end + tag.group().length();
                } else {
                    do {
                        out.append(sql.charAt(i++));
                    } while (i < sql.length() && Character.isDigit(sql.charAt(i)));
                }
            } else if (Character.isLetter(c) || c == '_') {
                do {
                    out.append(sql.charAt(i++));
                } while (i < sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_'
                        || sql.charAt(i) == '$'));
            } else if (Character.isDigit(c)) {
                boolean hex = sql.startsWith("0x", i) || sql.startsWith("0X", i);
                i++;
                while (i < sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_'
                        || sql.charAt(i) == '.' || !hex && (sql.charAt(i) == '+' || sql.charAt(i) == '-')
                                && (sql.charAt(i - 1) == 'e' || sql.charAt(i - 1) == 'E'))) {
                    i++;
                }
                out.append('?');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int closing(String sql, int open, char quote, boolean backslashEscapes) {
        for (int i = open + 1; i < sql.length(); i++) {
            if (backslashEscapes && sql.charAt(i) == '\\') {
                i++;
            } else if (sql.charAt(i) == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i++;
                } else {
                    return i;
                }
            }
        }
        return -1;
    }

    /** Remove o E, X, N ou B que antecede um texto. */
    private static void dropPrefix(StringBuilder out) {
        int last = out.length() - 1;
        if (last >= 0 && "eExXnNbB".indexOf(out.charAt(last)) >= 0
                && (last == 0 || !Character.isLetterOrDigit(out.charAt(last - 1)))) {
            out.setLength(last);
        }
    }

    private static String lastWord(StringBuilder out) {
        String text = out.toString().stripTrailing();
        int start = text.length();
        while (start > 0 && Character.isLetter(text.charAt(start - 1))) {
            start--;
        }
        return text.substring(start).toLowerCase(Locale.ROOT);
    }
}
