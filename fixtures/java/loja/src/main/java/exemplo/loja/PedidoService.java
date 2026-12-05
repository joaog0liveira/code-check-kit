package exemplo.loja;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PedidoService {

    public record Resumo(Long id, List<String> itens) {}

    private final PedidoRepository pedidos;

    public PedidoService(PedidoRepository pedidos) {
        this.pedidos = pedidos;
    }

    @Transactional(readOnly = true)
    public List<Resumo> listar() {
        return pedidos.comItens().stream()
                .map(pedido -> new Resumo(pedido.id(), pedido.itens().stream().map(Item::nome).toList()))
                .toList();
    }
}
