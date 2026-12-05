package dev.codecheckkit.test.samples.endpoint.bad;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PedidoController implements PedidoApi {
    @PostMapping public void criar() {}
    @PutMapping public void trocar() {}
    @PatchMapping public void ajustar() {}
    @DeleteMapping public void apagar() {}
    @RequestMapping(method = RequestMethod.POST) public void enviar() {}
    @RequestMapping("/tudo") public void qualquerVerbo() {}
    @Override public void declaradoNaInterface() {}
}
