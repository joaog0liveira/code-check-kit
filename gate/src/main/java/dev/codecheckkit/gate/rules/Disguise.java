package dev.codecheckkit.gate.rules;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Escritas que um leitor vê como título ou item de um arquivo estrito (regras e lições), mas que não estão no
 * formato. Nunca podem ser ignoradas em silêncio.
 */
public final class Disguise {

    private static final Pattern DECORATION =
            Pattern.compile("^(?:[\\s\\p{Z}\\u200B\\u200C\\u200D\\uFEFF>*_+#＃-]|\\d+[.)])+");
    private static final Pattern UNDERLINE = Pattern.compile("\\s*(-{3,}|=+)\\s*");
    private static final Pattern DISGUISED_ITEM = Pattern.compile(
            "^[\\s\\p{Z}\\u200B\\uFEFF>]*((?:[-*+•]|\\d+[.)])[\\s\\p{Z}\\u200B]*)?([*_`]*)(\\p{L}+)[*_`]*[\\s\\p{Z}]*:.*");

    private Disguise() {}

    /** Algo como "R-001" ou "M-001" escrito de um jeito que não é o título do formato. */
    public static boolean heading(String line, String next, String prefix) {
        String bare = DECORATION.matcher(line).replaceFirst("");
        boolean start = Pattern.compile("(?i)" + prefix + "-\\d+.*").matcher(bare).matches();
        boolean title = Pattern.compile("(?i)" + prefix + "-\\d+[\\s\\p{Z}]*[—–:-].*").matcher(bare).matches();
        return start && (bare.length() < line.length() || title || UNDERLINE.matcher(next).matches());
    }

    /**
     * Um item escrito de um jeito que a leitura estrita não pega. {@code always} são as chaves tão importantes que
     * qualquer linha com elas conta; as outras só contam se vierem decoradas.
     */
    public static boolean item(String line, Set<String> keys, Set<String> always) {
        Matcher item = DISGUISED_ITEM.matcher(line);
        if (!item.matches()) {
            return false;
        }
        String key = plain(item.group(3));
        boolean decorated = item.group(1) != null || !item.group(2).isEmpty();
        return always.contains(key) || decorated && keys.contains(key);
    }

    /** Minúsculas e sem acentos: "situação" e "situacao" são a mesma chave. */
    public static String plain(String text) {
        return Normalizer.normalize(text.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }
}
