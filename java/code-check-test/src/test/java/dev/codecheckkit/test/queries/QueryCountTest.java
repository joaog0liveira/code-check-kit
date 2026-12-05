package dev.codecheckkit.test.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.zaxxer.hikari.HikariDataSource;
import dev.codecheckkit.test.EvidenceWriter;
import dev.codecheckkit.test.ProjectConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class QueryCountTest {

    @TempDir
    Path out;

    private final HikariDataSource pool = pool();
    private final JdbcTemplate jdbc = new JdbcTemplate(DataSourceWrapper.wrap(pool));

    private static HikariDataSource pool() {
        HikariDataSource pool = new HikariDataSource();
        pool.setJdbcUrl("jdbc:h2:mem:consultas");
        return pool;
    }

    @AfterEach
    void close() {
        pool.close();
    }

    @RestController
    class Repetidas {
        @GetMapping("/iguais/{vezes}")
        String iguais(@PathVariable("vezes") int vezes) {
            for (int i = 0; i < vezes; i++) {
                jdbc.queryForObject("select 'segredo' || " + i, String.class);
            }
            return "ok";
        }

        @GetMapping("/diferentes")
        String diferentes() {
            for (String column : new String[] {"a", "b", "c", "d", "e", "f"}) {
                jdbc.queryForObject("select 1 as " + column, Integer.class);
            }
            return "ok";
        }

        @GetMapping("/lote")
        String lote() {
            jdbc.execute("create table if not exists t(n int)");
            jdbc.batchUpdate("insert into t(n) values (?)",
                    java.util.stream.IntStream.range(0, 20).mapToObj(i -> new Object[] {i}).toList());
            return "ok";
        }
    }

    private Optional<EvidenceWriter> writer() {
        return EvidenceWriter.fromEnvironment(Map.of("CODECHECK_OUT", out.toString()), "consultas");
    }

    private MockMvc mvc(Optional<EvidenceWriter> writer) {
        return MockMvcBuilders.standaloneSetup(new Repetidas())
                .addFilters(new RequestQueryFilter(new ProjectConfig(out, Map.of(), false, 5, null), writer))
                .build();
    }

    private String evidence() throws IOException {
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(out)) {
            for (Path file : files.toList()) {
                text.append(Files.readString(file));
            }
        }
        return text.toString();
    }

    @Test
    @Order(1)
    @MaxQueries(2)
    void limiteTotalDoTesteBarra() {
        assertThatThrownBy(() -> mvc(writer()).perform(get("/iguais/3")))
                .isInstanceOf(AssertionError.class).hasMessageContaining("3 consultas");
    }

    @Test
    @Order(2)
    void limiteNaoVazaParaOTesteSeguinte() throws Exception {
        mvc(writer()).perform(get("/iguais/3"));
        assertThat(evidence()).contains("\"limiteTotal\":null");
    }

    @Test
    @Order(3)
    void consultaRepetidaAcimaDoLimiteBarraSemMostrarValores() throws Exception {
        assertThatThrownBy(() -> mvc(writer()).perform(get("/iguais/6")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("select ? || ?")
                .hasMessageNotContaining("segredo");
        assertThat(evidence())
                .contains("\"maiorRepeticao\":6", "\"total\":6", "\"requisicao\":\"GET /iguais/{vezes}\"")
                .doesNotContain("segredo");
    }

    @Test
    @Order(4)
    void noLimiteOuComConsultasDiferentesPassa() throws Exception {
        MockMvc mvc = mvc(writer());
        mvc.perform(get("/iguais/5"));
        mvc.perform(get("/diferentes"));
    }

    @Test
    @Order(5)
    void requisicoesNaoSomamEConsultaForaDeRequisicaoNaoConta() throws Exception {
        jdbc.queryForObject("select 1", Integer.class);
        MockMvc mvc = mvc(writer());
        mvc.perform(get("/iguais/3"));
        mvc.perform(get("/iguais/3"));
        assertThat(evidence().lines()).hasSize(2).allMatch(line -> line.contains("\"total\":3"));
    }

    @Test
    @Order(6)
    void loteContaUmaVez() throws Exception {
        mvc(writer()).perform(get("/lote"));
        assertThat(evidence()).contains("\"total\":2");
    }

    @Test
    @Order(7)
    void semGateOLimiteAindaQuebraOTesteENadaEhGravado() throws IOException {
        assertThatThrownBy(() -> mvc(Optional.empty()).perform(get("/iguais/6"))).isInstanceOf(AssertionError.class);
        assertThat(evidence()).isEmpty();
    }

    @Test
    @Order(8)
    void dataSourceEmbrulhadoContinuaSendoDoMesmoTipo() throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("pool", HikariDataSource.class, QueryCountTest::pool);
            context.register(QueryCountAutoConfiguration.class);
            context.refresh();
            HikariDataSource wrapped = context.getBean(HikariDataSource.class);
            try (Connection connection = wrapped.getConnection(); Statement statement = connection.createStatement()) {
                QueryRecorder.start();
                statement.execute("select 1");
                assertThat(QueryRecorder.stop().total()).isEqualTo(1);
            }
            assertThat(wrapped.unwrap(HikariDataSource.class)).isNotNull();
            assertThat(wrapped.getHikariPoolMXBean().getTotalConnections()).isPositive();
        }
    }

    @Test
    @Order(9)
    void dataSourceSobreOutroNaoContaEmDobro() throws Exception {
        DataSource outer = DataSourceWrapper.wrap(new LazyConnectionDataSourceProxy(DataSourceWrapper.wrap(pool)));
        QueryRecorder.start();
        new JdbcTemplate(outer).queryForObject("select 1", Integer.class);
        assertThat(QueryRecorder.stop().total()).isEqualTo(1);
    }

    @Test
    @Order(10)
    @MaxQueries(value = 1000, repeated = 1000)
    void repeticaoNaoPodeSerAfrouxadaPeloTeste() {
        assertThatThrownBy(() -> mvc(writer()).perform(get("/iguais/6")))
                .isInstanceOf(AssertionError.class).hasMessageContaining("limite 5");
    }
}
