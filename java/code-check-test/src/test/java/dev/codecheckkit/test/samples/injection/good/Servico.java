package dev.codecheckkit.test.samples.injection.good;

import org.springframework.beans.factory.annotation.Autowired;

public class Servico {
    private final Object dependencia;
    @Autowired public Servico(Object dependencia) { this.dependencia = dependencia; }
}
