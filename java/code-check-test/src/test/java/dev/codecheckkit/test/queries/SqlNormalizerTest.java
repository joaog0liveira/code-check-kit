package dev.codecheckkit.test.queries;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlNormalizerTest {

    @Test
    void valoresDiferentesViramAMesmaConsulta() {
        assertThat(SqlNormalizer.normalize("SELECT *  FROM t1\n WHERE id = 7"))
                .isEqualTo(SqlNormalizer.normalize("select * from t1 where id = 8"))
                .isEqualTo("select * from t1 where id = ?");
    }

    @Test
    void textosEComentariosNaoVazam() {
        assertThat(SqlNormalizer.normalize("select * from t where nome = 'Ana' and obs = 'd''Avila 123' /* cpf 999 */"))
                .isEqualTo("select * from t where nome = ? and obs = ?");
        assertThat(SqlNormalizer.normalize("select $$texto livre$$ -- senha abc\n from t where v = 1.5"))
                .isEqualTo("select ? from t where v = ?");
    }

    @Test
    void listasDeTamanhosDiferentesSaoIguais() {
        assertThat(SqlNormalizer.normalize("select 1 from t where id in (1,2,3)"))
                .isEqualTo(SqlNormalizer.normalize("select 1 from t where id IN ( ? )"))
                .isEqualTo("select ? from t where id in (?)");
    }

    @Test
    void formasMenosComunsDeLiteralNaoVazam() {
        for (String sql : new String[] {
            "select * from t where a = 'O\\'Brien-SEGREDO1' and b = 'ok'",
            "select * from t where a = E'x\\'SEGREDO2'",
            "select $marca$SEGREDO3$marca$ from t",
            "select * from t where a = \"SEGREDO4\"",
            "select * from t where a = 0xDEADBEEF and b = 1e10 and c = 2.5E3 and d = 12_000",
            "select * from t where a = 'SEGREDO5 sem fim"}) {
            assertThat(SqlNormalizer.normalize(sql)).as(sql)
                    .doesNotContain("segredo", "deadbeef", "1e10", "e3", "000");
        }
    }

    @Test
    void identificadoresEntreAspasContinuamDistinguindoConsultas() {
        assertThat(SqlNormalizer.normalize("select \"u\".id from \"usuario\" \"u\""))
                .contains("\"usuario\"").isNotEqualTo(SqlNormalizer.normalize("select \"u\".id from \"pedido\" \"u\""));
    }

    @Test
    void barraInvertidaEmTextoPadraoNaoEsconderOResto() {
        assertThat(SqlNormalizer.normalize("select * from t where a = 'c:\\' and b = 'SEGREDO6'"))
                .doesNotContain("segredo");
    }
}
