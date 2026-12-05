package dev.codecheckkit.test.rules;

import static org.assertj.core.api.Assertions.assertThat;
import dev.codecheckkit.annotations.RuleId;
import org.junit.jupiter.api.Test;

class StructureRulesTest {

    @Test
    void endpointQueAlteraDadosSemAutorizacaoFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.ENDPOINT_AUTHORIZATION, "endpoint.bad"));
        assertThat(violations).contains("PedidoController.criar", "PedidoController.trocar", "PedidoController.ajustar",
                "PedidoController.apagar", "PedidoController.enviar", "PedidoController.qualquerVerbo",
                "PedidoController.declaradoNaInterface");
    }

    @Test
    void endpointAutorizadoPublicoOuDeLeituraPassa() {
        assertThat(Rules.violations(RuleId.ENDPOINT_AUTHORIZATION, "endpoint.good")).isEmpty();
    }

    @Test
    void entidadeDevolvidaPeloControllerFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.ENTITY_EXPOSURE, "entity.bad"));
        assertThat(violations).contains("ClienteController.um", "ClienteController.lista", "ClienteController.envelope");
        assertThat(Rules.violations(RuleId.ENTITY_EXPOSURE, "entity.good")).isEmpty();
    }

    @Test
    void controllerComRepositoryFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.CONTROLLER_REPOSITORY, "repository.bad"));
        assertThat(violations).contains("CampoController", "PedidoRepository", "ConstrutorController", "ConsultaDao");
        assertThat(Rules.violations(RuleId.CONTROLLER_REPOSITORY, "repository.good")).isEmpty();
    }

    @Test
    void injecaoPorCampoFalha() {
        String violations = String.join("\n", Rules.violations(RuleId.FIELD_INJECTION, "injection.bad"));
        assertThat(violations).contains("Servico.porSpring", "Servico.porPadrao");
        assertThat(Rules.violations(RuleId.FIELD_INJECTION, "injection.good")).isEmpty();
    }

    @Test
    void pacoteSemControllerNaoEhViolacao() {
        assertThat(Rules.violations(RuleId.ENDPOINT_AUTHORIZATION, "injection.good")).isEmpty();
    }
}
