package dev.codecheckkit.gate.process;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

public interface CommandRunner {

    ProcessOutcome run(List<String> command, Duration timeout) throws IOException;
}
