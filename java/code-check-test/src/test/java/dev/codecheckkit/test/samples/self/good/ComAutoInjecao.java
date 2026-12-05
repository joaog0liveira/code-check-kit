package dev.codecheckkit.test.samples.self.good;

import org.springframework.transaction.annotation.Transactional;

public class ComAutoInjecao {
    private ComAutoInjecao proxy;
    @Transactional public void salvar() {}
    public void chamar() { proxy.salvar(); }
}
