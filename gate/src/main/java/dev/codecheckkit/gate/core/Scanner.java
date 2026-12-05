package dev.codecheckkit.gate.core;

import java.io.IOException;

public interface Scanner {

    String id();

    boolean runsIn(Mode mode);

    CheckResult run(ScanContext context) throws IOException;
}
