package dev.codecheckkit.test.samples.instance.bad;

import org.springframework.transaction.annotation.Transactional;

public class Cobranca {
    @Transactional public void cobrar() {}
}
