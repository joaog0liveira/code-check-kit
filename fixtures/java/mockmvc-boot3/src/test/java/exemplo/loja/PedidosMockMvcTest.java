package exemplo.loja;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.codecheckkit.test.queries.MaxQueries;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PedidosMockMvcTest {

    @Autowired
    MockMvc mvc;

    @Test
    @MaxQueries(0)
    void limiteZeroPrecisaBarrar() throws Exception {
        mvc.perform(get("/pedidos")).andExpect(status().isOk());
    }
}
