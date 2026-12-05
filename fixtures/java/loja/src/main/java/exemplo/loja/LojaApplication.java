package exemplo.loja;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class LojaApplication {

    public static void main(String[] args) {
        SpringApplication.run(LojaApplication.class, args);
    }

    @Bean
    CommandLineRunner dados(PedidoRepository pedidos) {
        return args -> {
            for (int i = 0; i < 10; i++) {
                Pedido pedido = new Pedido();
                pedido.adicionar("caneta");
                pedido.adicionar("caderno");
                pedidos.save(pedido);
            }
        };
    }
}
