package dev.codecheckkit.test.rules;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static dev.codecheckkit.test.rules.StructureRules.condition;
import static dev.codecheckkit.test.rules.StructureRules.violation;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaEnumConstant;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import java.util.List;
import java.util.stream.Stream;

/** Situações em que o Spring ignora uma anotação sem avisar. */
public final class ProxyRules {

    private static final List<String> TRANSACTIONS = List.of(
            "org.springframework.transaction.annotation.Transactional", "jakarta.transaction.Transactional");
    private static final List<String> PROXIED = Stream.concat(TRANSACTIONS.stream(), Stream.of(
            "org.springframework.security.access.prepost.PreAuthorize", "dev.codecheckkit.annotations.Audited")).toList();

    private ProxyRules() {}

    public static ArchRule ignoredByProxy() {
        return classes().should(condition("não anotar o que o proxy não alcança", (type, events) -> {
            if (type.getModifiers().contains(JavaModifier.FINAL) && !type.isRecord() && !type.isEnum() && annotated(type)) {
                violation(events, type, type.getName() + " é final e o proxy não consegue estendê-la");
            }
            for (JavaMethod method : type.getMethods()) {
                if (!annotated(method)) {
                    continue;
                }
                Stream.of(JavaModifier.PRIVATE, JavaModifier.FINAL, JavaModifier.STATIC)
                        .filter(method.getModifiers()::contains).findFirst()
                        .ifPresent(modifier -> violation(events, type, type.getName() + "." + method.getName()
                                + " é " + modifier.name().toLowerCase() + ": a anotação é ignorada"));
            }
        })).allowEmptyShould(true);
    }

    public static ArchRule selfInvocation() {
        return classes().should(condition("não chamar por dentro um método anotado", (type, events) -> {
            // Quem injeta o próprio proxy chama por ele, e a anotação vale.
            if (type.getFields().stream().anyMatch(field -> field.getRawType().equals(type))) {
                return;
            }
            type.getMethodCallsFromSelf().forEach(call -> internal(events, type, call,
                    call.getTarget().resolveMember().orElse(null)));
            type.getMethodReferencesFromSelf().forEach(reference -> internal(events, type, reference,
                    reference.getTarget().resolveMember().orElse(null)));
        })).allowEmptyShould(true);
    }

    public static ArchRule directInstantiation() {
        return classes().should(condition("não criar com new o que depende do proxy", (type, events) -> {
            for (JavaConstructorCall call : type.getConstructorCallsFromSelf()) {
                JavaClass created = call.getTargetOwner();
                JavaCodeUnit origin = call.getOrigin();
                boolean chaining = origin.isConstructor() && type.isAssignableTo(created.getName());
                boolean factory = origin.isMethod() && Spring.has(origin, "org.springframework.context.annotation.Bean");
                boolean proxied = !created.isAnnotation()
                        && (annotated(created) || created.getMethods().stream().anyMatch(ProxyRules::annotated));
                if (proxied && !chaining && !factory && !created.equals(type)) {
                    violation(events, type, type.getName() + "." + origin.getName() + " cria "
                            + created.getSimpleName() + " com new: as anotações dela são ignoradas");
                }
            }
        })).allowEmptyShould(true);
    }

    private static void internal(ConditionEvents events, JavaClass type, JavaAccess<?> access, Object resolved) {
        if (!(resolved instanceof JavaMethod target) || !access.getTargetOwner().equals(type)) {
            return;
        }
        boolean bypassed = PROXIED.stream().filter(annotation -> Spring.has(target, annotation))
                .anyMatch(annotation -> !sameTransaction(access.getOrigin(), target, annotation));
        if (bypassed) {
            violation(events, type, type.getName() + "." + access.getOrigin().getName() + " chama " + target.getName()
                    + " por dentro: a anotação é ignorada");
        }
    }

    /** Chamar um método transacional de dentro de uma transação, sem propagação própria, não muda nada. */
    private static boolean sameTransaction(JavaCodeUnit origin, JavaMethod target, String annotation) {
        if (!TRANSACTIONS.contains(annotation)) {
            return false;
        }
        boolean already = TRANSACTIONS.stream()
                .anyMatch(other -> Spring.has(origin, other) || Spring.has(origin.getOwner(), other));
        return already && !ownPropagation(target, annotation);
    }

    private static boolean ownPropagation(JavaMethod target, String annotation) {
        if (!target.isAnnotatedWith(annotation)) {
            return false;
        }
        var declared = target.getAnnotationOfType(annotation);
        Object value = declared.get("propagation").or(() -> declared.get("value")).orElse(null);
        return value instanceof JavaEnumConstant constant && !constant.name().equals("REQUIRED");
    }

    private static boolean annotated(CanBeAnnotated element) {
        return PROXIED.stream().anyMatch(annotation -> Spring.has(element, annotation));
    }
}
