package dev.codecheckkit.test.rules;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.function.BiConsumer;

/** Autorização, vazamento de entidade, camadas e injeção. */
public final class StructureRules {

    private static final String PRE_AUTHORIZE = "org.springframework.security.access.prepost.PreAuthorize";
    private static final String PUBLIC_ENDPOINT = "dev.codecheckkit.annotations.PublicEndpoint";
    private static final List<String> ENTITIES = List.of("jakarta.persistence.Entity", "javax.persistence.Entity");
    private static final List<String> INJECTIONS = List.of("org.springframework.beans.factory.annotation.Autowired",
            "jakarta.inject.Inject", "javax.inject.Inject");

    private StructureRules() {}

    public static ArchRule endpointAuthorization() {
        return classes().that(Spring.CONTROLLER).should(condition(
                "autorizar os endpoints que alteram dados", (controller, events) ->
                        Spring.methods(controller).forEach((method, declarations) -> {
                            if (Spring.writes(controller, declarations) && !authorized(controller, declarations)) {
                                violation(events, controller, controller.getName() + "." + method.getName()
                                        + " altera dados sem @PreAuthorize nem @PublicEndpoint");
                            }
                        }))).allowEmptyShould(true);
    }

    public static ArchRule entityExposure() {
        return classes().that(Spring.CONTROLLER).should(condition(
                "não devolver entidade JPA", (controller, events) ->
                        Spring.methods(controller).forEach((method, declarations) -> {
                            if (Spring.isHandler(declarations)) {
                                method.getReturnType().getAllInvolvedRawTypes().stream()
                                        .filter(type -> ENTITIES.stream().anyMatch(type::isAnnotatedWith))
                                        .forEach(type -> violation(events, controller, controller.getName() + "."
                                                + method.getName() + " devolve a entidade " + type.getSimpleName()));
                            }
                        }))).allowEmptyShould(true);
    }

    public static ArchRule controllerRepository() {
        return classes().that(Spring.CONTROLLER).should(condition(
                "não depender de repository", (controller, events) -> {
                    for (JavaField field : controller.getAllFields()) {
                        repository(events, controller, field.getRawType());
                    }
                    controller.getConstructors().forEach(constructor -> constructor.getRawParameterTypes()
                            .forEach(type -> repository(events, controller, type)));
                })).allowEmptyShould(true);
    }

    public static ArchRule fieldInjection() {
        return classes().should(condition("não injetar por campo", (type, events) -> {
            for (JavaField field : type.getFields()) {
                if (INJECTIONS.stream().anyMatch(annotation -> Spring.has(field, annotation))) {
                    violation(events, type, type.getName() + "." + field.getName() + " é injetado por campo");
                }
            }
        })).allowEmptyShould(true);
    }

    private static boolean authorized(JavaClass controller, List<JavaMethod> declarations) {
        return Spring.has(controller, PRE_AUTHORIZE) || Spring.has(controller, PUBLIC_ENDPOINT)
                || declarations.stream().anyMatch(method -> Spring.has(method, PRE_AUTHORIZE)
                        || Spring.has(method, PUBLIC_ENDPOINT)
                        || Spring.has(method.getOwner(), PRE_AUTHORIZE));
    }

    private static void repository(ConditionEvents events, JavaClass controller, JavaClass type) {
        if (type.isAssignableTo("org.springframework.data.repository.Repository")
                || Spring.has(type, "org.springframework.stereotype.Repository")) {
            violation(events, controller, controller.getName() + " acessa direto o repository " + type.getSimpleName());
        }
    }

    static ArchCondition<JavaClass> condition(String description, BiConsumer<JavaClass, ConditionEvents> check) {
        return new ArchCondition<>(description) {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                check.accept(type, events);
            }
        };
    }

    static void violation(ConditionEvents events, JavaClass type, String message) {
        events.add(SimpleConditionEvent.violated(type, message));
    }
}
