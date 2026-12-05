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
}
