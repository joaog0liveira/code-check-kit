package dev.codecheckkit.test.rules;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.test.CodeCheckRules;
import java.util.List;

final class Rules {

    private Rules() {}

    static JavaClasses samples(String name) {
        return new ClassFileImporter().importPackages("dev.codecheckkit.test.samples." + name);
    }

    static List<String> violations(RuleId rule, String samples) {
        return CodeCheckRules.rule(rule).evaluate(samples(samples)).getFailureReport().getDetails();
    }
}
