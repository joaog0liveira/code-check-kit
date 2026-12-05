package dev.codecheckkit.test.samples.injection.bad;

import jakarta.inject.Inject;
import org.springframework.beans.factory.annotation.Autowired;

public class Servico {
    @Autowired Object porSpring;
    @Inject Object porPadrao;
}
