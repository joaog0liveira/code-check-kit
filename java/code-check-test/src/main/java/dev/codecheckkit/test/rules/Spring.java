package dev.codecheckkit.test.rules;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaEnumConstant;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Anotações reconhecidas pelo nome, para a biblioteca não impor versão de Spring ao projeto. */
final class Spring {

    private static final String WEB = "org.springframework.web.bind.annotation.";
    private static final String REQUEST_MAPPING = WEB + "RequestMapping";
    private static final List<String> WRITING = List.of(
            WEB + "PostMapping", WEB + "PutMapping", WEB + "PatchMapping", WEB + "DeleteMapping");
    private static final Set<String> WRITING_VERBS = Set.of("POST", "PUT", "PATCH", "DELETE");

    static final DescribedPredicate<JavaClass> CONTROLLER = DescribedPredicate.describe("controllers",
            type -> !type.isAnnotation() && has(type, "org.springframework.stereotype.Controller"));

    private Spring() {}

    static boolean has(CanBeAnnotated element, String annotation) {
        return element.isAnnotatedWith(annotation) || element.isMetaAnnotatedWith(annotation);
    }

    /**
     * Os métodos que a classe de fato expõe, cada um acompanhado das declarações de mesma assinatura
     * em superclasses e interfaces, de onde o Spring também lê anotações.
     */
    static Map<JavaMethod, List<JavaMethod>> methods(JavaClass type) {
        List<JavaClass> hierarchy = new ArrayList<>();
        hierarchy.add(type);
        hierarchy.addAll(type.getAllRawSuperclasses());
        hierarchy.addAll(type.getAllRawInterfaces());
        Map<String, List<JavaMethod>> bySignature = new LinkedHashMap<>();
        for (JavaClass declaring : hierarchy) {
            if (declaring.getName().startsWith("java.")) {
                continue;
            }
            for (JavaMethod method : declaring.getMethods()) {
                bySignature.computeIfAbsent(signature(method), key -> new ArrayList<>()).add(method);
            }
        }
        return bySignature.values().stream().collect(Collectors.toMap(List::getFirst, list -> list,
                (first, second) -> first, LinkedHashMap::new));
    }

    private static String signature(JavaMethod method) {
        return method.getName() + method.getRawParameterTypes().stream().map(JavaClass::getName)
                .collect(Collectors.joining(",", "(", ")"));
    }

    static boolean isHandler(List<JavaMethod> declarations) {
        return declarations.stream().anyMatch(method -> has(method, REQUEST_MAPPING)
                || WRITING.stream().anyMatch(annotation -> has(method, annotation))
                || has(method, WEB + "GetMapping"));
    }

    /** Verdadeiro quando o endpoint aceita um verbo que altera dados. */
    static boolean writes(JavaClass controller, List<JavaMethod> declarations) {
        for (JavaMethod method : declarations) {
            if (WRITING.stream().anyMatch(annotation -> has(method, annotation))) {
                return true;
            }
            if (method.isAnnotatedWith(REQUEST_MAPPING)) {
                Set<String> verbs = verbs(method.getAnnotationOfType(REQUEST_MAPPING));
                if (verbs.isEmpty()) {
                    verbs = controller.tryGetAnnotationOfType(REQUEST_MAPPING).map(Spring::verbs).orElse(Set.of());
                }
                // Sem verbo declarado, o mapeamento aceita todos.
                return verbs.isEmpty() || verbs.stream().anyMatch(WRITING_VERBS::contains);
            }
        }
        return false;
    }

    private static Set<String> verbs(JavaAnnotation<?> mapping) {
        Object value = mapping.get("method").orElse(null);
        if (!(value instanceof Object[] constants)) {
            return Set.of();
        }
        return java.util.Arrays.stream(constants).map(constant -> ((JavaEnumConstant) constant).name())
                .collect(Collectors.toSet());
    }
}
