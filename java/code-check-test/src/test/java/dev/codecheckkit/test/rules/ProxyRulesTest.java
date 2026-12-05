package dev.codecheckkit.test.rules;

import static org.assertj.core.api.Assertions.assertThat;
import dev.codecheckkit.annotations.RuleId;
import org.junit.jupiter.api.Test;

class ProxyRulesTest {

    @Test
    void anotacaoEmMetodoQueOProxyNaoAlcancaFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.IGNORED_BY_PROXY, "ignored.bad"));
        assertThat(violations).contains("Servico.particular", "Servico.fixo", "Servico.estatico", "Servico.padrao", "Selado");
        assertThat(Rules.violations(RuleId.IGNORED_BY_PROXY, "ignored.good")).isEmpty();
    }

    @Test
    void chamadaInternaAMetodoAnotadoFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.SELF_INVOCATION, "self.bad"));
        assertThat(violations).contains("Servico.direto chama salvar", "Servico.referencia chama apagar",
                "Servico.comOutraAnotacao chama promover", "Servico.esperaTransacaoNova chama registrar");
    }

    @Test
    void chamadaPorOutroBeanOuDentroDaMesmaTransacaoPassa() {
        assertThat(Rules.violations(RuleId.SELF_INVOCATION, "self.good")).isEmpty();
    }

    @Test
    void criarComNewClasseQueDependeDoProxyFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.DIRECT_INSTANTIATION, "instance.bad"));
        assertThat(violations).contains("Pedido.fechar", "Cobranca");
        assertThat(Rules.violations(RuleId.DIRECT_INSTANTIATION, "instance.good")).isEmpty();
    }
}
