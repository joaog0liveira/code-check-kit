package dev.codecheckkit.test.samples.ignored.bad;

import dev.codecheckkit.annotations.Audited;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;

public class Servico {
    @Transactional private void particular() {}
    @PreAuthorize("isAuthenticated()") public final void fixo() {}
    @Audited public static void estatico() {}
    @jakarta.transaction.Transactional private void padrao() {}
}
