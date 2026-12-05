package dev.codecheckkit.gate.process;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Monta um {@code docker run} descartável, com a rede desligada por padrão. */
public final class DockerCommand {

    private final String image;
    private final List<String> options = new ArrayList<>();
    private final List<String> arguments = new ArrayList<>();
    private boolean network;

    private DockerCommand(String image) {
        this.image = image;
    }

    public static DockerCommand image(String reference) {
        return new DockerCommand(reference);
    }

    public DockerCommand readOnly(Path host, String target) {
        return mount("type=bind,source=" + safe(host) + ",target=" + target + ",readonly");
    }

    public DockerCommand writable(Path host, String target) {
        return mount("type=bind,source=" + safe(host) + ",target=" + target);
    }

    public DockerCommand volume(String name, String target) {
        return mount("type=volume,source=" + name + ",target=" + target);
    }

    public DockerCommand env(String name, String value) {
        options.add("-e");
        options.add(name + "=" + value);
        return this;
    }

    public DockerCommand network(boolean enabled) {
        this.network = enabled;
        return this;
    }

    public DockerCommand args(String... values) {
        arguments.addAll(List.of(values));
        return this;
    }

    public List<String> build() {
        List<String> command = new ArrayList<>(List.of("docker", "run", "--rm"));
        if (!network) {
            command.add("--network");
            command.add("none");
        }
        command.addAll(options);
        command.add(image);
        command.addAll(arguments);
        return List.copyOf(command);
    }

    private DockerCommand mount(String specification) {
        options.add("--mount");
        options.add(specification);
        return this;
    }

    private static String safe(Path host) {
        String path = host.toAbsolutePath().toString();
        if (path.contains(",")) {
            throw new IllegalArgumentException("O Docker não aceita vírgula no caminho: " + path);
        }
        return path;
    }
}
