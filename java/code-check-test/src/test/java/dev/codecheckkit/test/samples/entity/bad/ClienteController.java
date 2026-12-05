package dev.codecheckkit.test.samples.entity.bad;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClienteController {
    @GetMapping("/um") public Cliente um() { return null; }
    @GetMapping("/lista") public List<Cliente> lista() { return null; }
    @GetMapping("/envelope") public ResponseEntity<List<Cliente>> envelope() { return null; }
}
