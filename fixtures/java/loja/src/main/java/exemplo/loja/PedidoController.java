package exemplo.loja;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PedidoController {

    private final PedidoService servico;

    public PedidoController(PedidoService servico) {
        this.servico = servico;
    }

    @GetMapping("/pedidos")
    public List<PedidoService.Resumo> listar() {
        return servico.listar();
    }

    @PostMapping("/pedidos/reprocessar")
    @PreAuthorize("hasRole('ADMIN')")
    public void reprocessar() {
    }
}
