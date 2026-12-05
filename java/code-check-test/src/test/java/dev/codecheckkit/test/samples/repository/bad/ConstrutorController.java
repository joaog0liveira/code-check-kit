package dev.codecheckkit.test.samples.repository.bad;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConstrutorController {
    public ConstrutorController(ConsultaDao dao) {}
}
