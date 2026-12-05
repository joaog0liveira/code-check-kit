package dev.codecheckkit.gate.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Pattern;

/** Imagens das ferramentas externas, sempre fixadas por digest. */
public record Images(String gitleaks, String semgrep, String trivy) {

    private static final Pattern PINNED = Pattern.compile(".+:.+@sha256:[0-9a-f]{64}");

    public Images {
        require(gitleaks);
        require(semgrep);
        require(trivy);
    }

    public static Images load() {
        try (InputStream stream = Images.class.getResourceAsStream("/images.json")) {
            if (stream == null) {
                throw new ConfigException("images.json não está no pacote do kit.");
            }
            return new ObjectMapper().readValue(stream, Images.class);
        } catch (IOException e) {
            throw new ConfigException("images.json: " + e.getMessage(), e);
        }
    }

    private static void require(String reference) {
        if (reference == null || !PINNED.matcher(reference).matches()) {
            throw new ConfigException("Imagem sem versão e digest fixados: " + reference);
        }
    }
}
