package dev.codecheckkit.test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Estenda no projeto e informe os pacotes:
 *
 * <pre>
 * class ArquiteturaTest extends CodeCheckArchitectureTest {
 *     protected String[] packages() { return new String[] {"com.exemplo"}; }
 * }
 * </pre>
 */
public abstract class CodeCheckArchitectureTest {

    protected abstract String[] packages();

    @TestFactory
    Stream<DynamicTest> codeCheck() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(packages());
        ProjectConfig config = ProjectConfig.find(Path.of(""));
        Optional<EvidenceWriter> evidence = EvidenceWriter.fromEnvironment(System.getenv(), "padroes");
        return CodeCheckRules.available().stream()
                .map(id -> DynamicTest.dynamicTest(id.id(), () -> RuleRun.run(id, classes, config, evidence)));
    }
}
