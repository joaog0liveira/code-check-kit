package dev.codecheckkit.test.samples.entity.good;

import dev.codecheckkit.test.samples.entity.bad.Cliente;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClienteController {
    public record Resumo(Long id) {}
    @GetMapping public List<Resumo> lista() { return null; }
    Cliente carregar() { return null; }
}
