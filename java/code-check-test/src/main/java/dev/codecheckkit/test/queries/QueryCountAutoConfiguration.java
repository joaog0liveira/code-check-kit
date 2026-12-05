package dev.codecheckkit.test.queries;

import dev.codecheckkit.test.EvidenceWriter;
import dev.codecheckkit.test.ProjectConfig;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Ativa o contador nos testes de integração só por a biblioteca estar no classpath. */
@AutoConfiguration
public class QueryCountAutoConfiguration {

    @Bean
    static BeanPostProcessor codeCheckDataSources() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource dataSource ? DataSourceWrapper.wrap(dataSource) : bean;
            }
        };
    }

    /** Só onde há Servlet: em aplicação sem ele, a biblioteca não pode derrubar o contexto. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "jakarta.servlet.Filter")
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class Web {

        @Bean
        RequestQueryFilter codeCheckQueryFilter() {
            return new RequestQueryFilter(ProjectConfig.find(Path.of("")),
                    EvidenceWriter.fromEnvironment(System.getenv(), "consultas"));
        }
    }
}
