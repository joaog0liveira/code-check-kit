package dev.codecheckkit.test;

import com.tngtech.archunit.lang.ArchRule;
import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.test.rules.StructureRules;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Catálogo das regras estáticas do kit. */
public final class CodeCheckRules {

    private static final Map<RuleId, Supplier<ArchRule>> RULES = new EnumMap<>(Map.of(
            RuleId.ENDPOINT_AUTHORIZATION, StructureRules::endpointAuthorization,
            RuleId.ENTITY_EXPOSURE, StructureRules::entityExposure,
            RuleId.CONTROLLER_REPOSITORY, StructureRules::controllerRepository,
            RuleId.FIELD_INJECTION, StructureRules::fieldInjection));

    private CodeCheckRules() {}

    public static ArchRule rule(RuleId id) {
        Supplier<ArchRule> rule = RULES.get(id);
        if (rule == null) {
            throw new IllegalArgumentException("Regra ainda não implementada: " + id.id());
        }
        return rule.get();
    }

    static Set<RuleId> available() {
        return RULES.keySet();
    }
}
