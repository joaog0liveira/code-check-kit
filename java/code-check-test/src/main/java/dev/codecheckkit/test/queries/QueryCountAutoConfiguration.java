package dev.codecheckkit.test.queries;

import dev.codecheckkit.test.EvidenceWriter;
import dev.codecheckkit.test.ProjectConfig;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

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

    @Bean
    RequestQueryFilter codeCheckQueryFilter() {
        return new RequestQueryFilter(ProjectConfig.find(Path.of("")),
                EvidenceWriter.fromEnvironment(System.getenv(), "consultas"));
    }
}
