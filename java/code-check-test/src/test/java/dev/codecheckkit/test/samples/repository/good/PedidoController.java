package dev.codecheckkit.test.samples.repository.good;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class PedidoController {
    public static class PedidoService {}
    private final PedidoService servico;
    public PedidoController(PedidoService servico) { this.servico = servico; }
}
