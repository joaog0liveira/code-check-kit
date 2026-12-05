package dev.codecheckkit.test.samples.ignored.good;

import org.springframework.transaction.annotation.Transactional;

@Transactional
public class Servico {
    @Transactional public void salvar() {}
    private void auxiliar() {}
    public final void fixoSemAnotacao() {}
}
