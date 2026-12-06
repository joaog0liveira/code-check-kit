package exemplo.loja;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PrecosTest {

    @Test
    void totalVemDoCatalogo() {
        assertThat(Precos.total(4, 1)).isEqualTo(1000);
    }
}
