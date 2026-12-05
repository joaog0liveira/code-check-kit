package dev.codecheckkit.test.queries;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.platform.commons.support.AnnotationSupport;

public class MaxQueriesExtension implements BeforeEachCallback, AfterEachCallback {

    record Limits(Integer total, Integer repeated) {}

    private static final ThreadLocal<Limits> CURRENT = new ThreadLocal<>();

    static Limits current() {
        Limits limits = CURRENT.get();
        return limits == null ? new Limits(null, null) : limits;
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        AnnotationSupport.findAnnotation(context.getRequiredTestMethod(), MaxQueries.class)
                .or(() -> AnnotationSupport.findAnnotation(context.getRequiredTestClass(), MaxQueries.class))
                .ifPresent(max -> CURRENT.set(new Limits(max.value(), max.repeated() < 0 ? null : max.repeated())));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        CURRENT.remove();
    }
}
