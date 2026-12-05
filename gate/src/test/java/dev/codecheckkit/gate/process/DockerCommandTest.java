package dev.codecheckkit.gate.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerCommandTest {

    @Test
    void desligaARedePorPadraoERemoveOContainer() {
        List<String> command = DockerCommand.image("img").args("scan", "/src").build();
        assertThat(command).startsWith("docker", "run", "--rm").containsSequence("--network", "none");
        assertThat(command).endsWith("img", "scan", "/src");
    }

    @Test
    void ligaARedeSoQuandoPedido() {
        assertThat(DockerCommand.image("img").network(true).build()).doesNotContain("--network");
    }

    @Test
    void montaPastasVolumesEVariaveis() {
        Path source = Path.of("Meus Projetos", "ação").toAbsolutePath();
        Path out = Path.of("saida").toAbsolutePath();
        List<String> command = DockerCommand.image("img")
                .readOnly(source, "/src").writable(out, "/out").volume("cache", "/cache").env("A", "b").build();
        assertThat(command).contains(
                "type=bind,source=" + source + ",target=/src,readonly",
                "type=bind,source=" + out + ",target=/out",
                "type=volume,source=cache,target=/cache",
                "A=b");
    }

    @Test
    void recusaCaminhoComVirgula() {
        assertThatThrownBy(() -> DockerCommand.image("img").readOnly(Path.of("a,b").toAbsolutePath(), "/src"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vírgula");
    }
}
