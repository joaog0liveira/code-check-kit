package dev.codecheckkit.test.samples.endpoint.good;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

public interface PedidoApi {
    @PostMapping("/interface") @PreAuthorize("isAuthenticated()") void declaradoNaInterface();
}
