package dev.codecheckkit.gate.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ImagesTest {

    private static final String PINNED = "repo/img:1.0@sha256:" + "a".repeat(64);

    @Test
    void aceitaReferenciaFixadaPorDigest() {
        assertThat(new Images(PINNED, PINNED, PINNED).gitleaks()).isEqualTo(PINNED);
    }

    @Test
    void recusaReferenciaSemDigest() {
        assertThatThrownBy(() -> new Images(PINNED, "repo/img:latest", PINNED))
                .isInstanceOf(ConfigException.class).hasMessageContaining("repo/img:latest");
        assertThatThrownBy(() -> new Images(PINNED, PINNED, "repo/img@sha256:abc"))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void asImagensDoKitEstaoFixadas() {
        Images images = Images.load();
        assertThat(images.gitleaks()).contains("gitleaks");
        assertThat(images.semgrep()).contains("semgrep");
        assertThat(images.trivy()).contains("trivy");
    }
}
