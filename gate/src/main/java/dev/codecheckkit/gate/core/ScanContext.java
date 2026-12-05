package dev.codecheckkit.gate.core;

import dev.codecheckkit.gate.config.Config;
import dev.codecheckkit.gate.config.Images;
import dev.codecheckkit.gate.process.CommandRunner;
import java.nio.file.Path;

public record ScanContext(Path projectDir, Path outDir, Path rulesDir, Mode mode, Images images, CommandRunner runner,
        Config config) {}
