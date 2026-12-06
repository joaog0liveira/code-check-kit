package dev.codecheckkit.gate.rules;

import java.util.List;

public record BusinessRule(String id, String title, boolean confirmed, List<String> tests) {

    public BusinessRule {
        tests = List.copyOf(tests);
    }
}
