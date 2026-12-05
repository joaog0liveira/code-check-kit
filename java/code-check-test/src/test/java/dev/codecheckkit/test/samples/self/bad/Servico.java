package dev.codecheckkit.test.samples.self.bad;

import dev.codecheckkit.annotations.Audited;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

public class Servico {
    @Transactional public void salvar() {}
    @Audited public void apagar() {}
    @PreAuthorize("hasRole('ADMIN')") public void promover() {}
    @Transactional(propagation = Propagation.REQUIRES_NEW) public void registrar() {}

    public void direto() { this.salvar(); }
    public Runnable referencia() { return this::apagar; }
    @Transactional public void comOutraAnotacao() { promover(); }
    @Transactional public void esperaTransacaoNova() { registrar(); }
}
