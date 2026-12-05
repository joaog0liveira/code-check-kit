package dev.codecheckkit.test.queries;

import java.util.Locale;
import java.util.regex.Pattern;

/** A forma de uma consulta, sem os valores: o que permite reconhecer repetições sem guardar dados. */
public final class SqlNormalizer {

    // Textos e comentários numa só passada, para um não ser confundido com o início do outro.
    private static final Pattern TEXT_OR_COMMENT =
            Pattern.compile("('(?:[^']|'')*'|\\$\\$.*?\\$\\$)|(/\\*.*?\\*/|--[^\\n]*)", Pattern.DOTALL);
    private static final Pattern NUMBER = Pattern.compile("\\b\\d+(\\.\\d+)?\\b");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern LIST = Pattern.compile("\\bin \\(\\s*\\?(\\s*,\\s*\\?)*\\s*\\)");

    private SqlNormalizer() {}

    public static String normalize(String sql) {
        String text = TEXT_OR_COMMENT.matcher(sql).replaceAll(match -> match.group(1) != null ? "?" : " ");
        text = NUMBER.matcher(text).replaceAll("?");
        text = SPACE.matcher(text).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
        return LIST.matcher(text).replaceAll("in (?)");
    }
}
