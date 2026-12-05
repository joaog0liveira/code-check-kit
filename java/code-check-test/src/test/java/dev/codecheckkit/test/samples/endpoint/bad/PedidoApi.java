package dev.codecheckkit.test.samples.endpoint.bad;

import org.springframework.web.bind.annotation.PostMapping;

public interface PedidoApi {
    @PostMapping("/interface") void declaradoNaInterface();
}
