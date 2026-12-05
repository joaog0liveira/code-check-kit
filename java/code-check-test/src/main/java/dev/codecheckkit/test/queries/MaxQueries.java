package dev.codecheckkit.test.queries;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Limite de consultas por requisição neste teste. Vale quando a requisição roda na thread do teste (MockMvc).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ExtendWith(MaxQueriesExtension.class)
public @interface MaxQueries {

    /** Total de consultas permitido. */
    int value();

    /** Repetições permitidas da mesma consulta. Só aperta: acima do limite do projeto, vale o do projeto. */
    int repeated() default -1;
}
