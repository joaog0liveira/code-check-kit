package dev.codecheckkit.gate.support;

import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class FakeRunner implements CommandRunner {

    public interface Behavior {
        ProcessOutcome apply(List<String> command) throws IOException;
    }

    public final List<List<String>> commands = new ArrayList<>();
    public final List<Map<String, String>> environments = new ArrayList<>();
    public final List<Path> directories = new ArrayList<>();
    private final Behavior behavior;

    public FakeRunner(Behavior behavior) {
        this.behavior = behavior;
    }

    @Override
    public ProcessOutcome run(List<String> command, Duration timeout, Path workingDir,
            Map<String, String> environment) throws IOException {
        commands.add(command);
        environments.add(environment);
        directories.add(workingDir);
        return behavior.apply(command);
    }

    public static ProcessOutcome exit(int code, String stdout, String stderr) {
        return new ProcessOutcome(code, false, stdout, stderr);
    }
}
