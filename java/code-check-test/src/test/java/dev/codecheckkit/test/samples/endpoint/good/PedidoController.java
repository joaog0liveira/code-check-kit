package dev.codecheckkit.test.samples.endpoint.good;

import dev.codecheckkit.annotations.PublicEndpoint;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PedidoController implements PedidoApi {
    @GetMapping public void listar() {}
    @RequestMapping(method = RequestMethod.GET) public void ver() {}
    @PostMapping @PreAuthorize("isAuthenticated()") public void criar() {}
    @PostMapping("/webhook") @PublicEndpoint("assinatura conferida no corpo") public void webhook() {}
    @PutMapping @SomenteAdmin public void trocar() {}
    @Override public void declaradoNaInterface() {}
    public void auxiliar() {}
}
