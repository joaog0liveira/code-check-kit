package dev.codecheckkit.gate.support;

import dev.codecheckkit.gate.process.CommandRunner;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class FakeRunner implements CommandRunner {

    public interface Behavior {
        ProcessOutcome apply(List<String> command) throws IOException;
    }

    public final List<List<String>> commands = new ArrayList<>();
    private final Behavior behavior;

    public FakeRunner(Behavior behavior) {
        this.behavior = behavior;
    }

    @Override
    public ProcessOutcome run(List<String> command, Duration timeout) throws IOException {
        commands.add(command);
        return behavior.apply(command);
    }

    public static ProcessOutcome exit(int code, String stdout, String stderr) {
        return new ProcessOutcome(code, false, stdout, stderr);
    }
}
