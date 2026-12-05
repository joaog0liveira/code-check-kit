package dev.codecheckkit.test.queries;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class AutoConfigurationTest {

    private static final AutoConfigurations KIT = AutoConfigurations.of(QueryCountAutoConfiguration.class);

    @Test
    void semApiDeServletOContextoSobe() {
        new ApplicationContextRunner().withConfiguration(KIT)
                .withClassLoader(new FilteredClassLoader(Filter.class))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void aplicacaoNaoWebNaoGanhaFiltroMasWebServletGanha() {
        new ApplicationContextRunner().withConfiguration(KIT)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("codeCheckQueryFilter"));
        new WebApplicationContextRunner().withConfiguration(KIT)
                .withBean(HikariDataSource.class, () -> {
                    HikariDataSource pool = new HikariDataSource();
                    pool.setJdbcUrl("jdbc:h2:mem:web");
                    return pool;
                })
                .run(context -> assertThat(context).hasBean("codeCheckQueryFilter"));
    }
}
