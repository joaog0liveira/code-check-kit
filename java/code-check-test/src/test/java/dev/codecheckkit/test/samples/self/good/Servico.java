package dev.codecheckkit.test.samples.self.good;

import org.springframework.transaction.annotation.Transactional;

public class Servico {
    private final Outro outro = null;
    @Transactional public void salvar() {}
    @Transactional public void emLote() { salvar(); }
    public void porOutroBean() { outro.salvar(); }
}
