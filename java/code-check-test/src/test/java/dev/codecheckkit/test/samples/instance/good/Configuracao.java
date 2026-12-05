package dev.codecheckkit.test.samples.instance.good;

import org.springframework.context.annotation.Bean;

public class Configuracao {
    public record Dados(String nome) {}
    @Bean public Cobranca cobranca() { return new Cobranca(); }
    public Dados dados() { return new Dados("x"); }
}
