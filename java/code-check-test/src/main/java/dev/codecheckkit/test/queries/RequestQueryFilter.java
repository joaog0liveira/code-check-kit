package dev.codecheckkit.test.queries;

import dev.codecheckkit.test.EvidenceWriter;
import dev.codecheckkit.test.ProjectConfig;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.Ordered;

/** Conta as consultas de cada requisição, grava a medição e quebra o teste quando um limite estoura. */
public class RequestQueryFilter implements Filter, Ordered {

    private static final String PATTERN = "org.springframework.web.servlet.HandlerMapping.bestMatchingPattern";

    private final ProjectConfig config;
    private final Optional<EvidenceWriter> evidence;

    public RequestQueryFilter(ProjectConfig config, Optional<EvidenceWriter> evidence) {
        this.config = config;
        this.evidence = evidence;
    }

    /** Antes de qualquer outro filtro: consultas de segurança também são da requisição. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (QueryRecorder.active()) {
            chain.doFilter(request, response);
            return;
        }
        QueryRecorder.start();
        QueryRecorder.Stats stats;
        try {
            chain.doFilter(request, response);
        } finally {
            stats = QueryRecorder.stop();
            record((HttpServletRequest) request, stats);
        }
        check((HttpServletRequest) request, stats);
    }

    private void record(HttpServletRequest request, QueryRecorder.Stats stats) {
        evidence.ifPresent(writer -> {
            MaxQueriesExtension.Limits limits = MaxQueriesExtension.current();
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("requisicao", name(request));
            line.put("total", stats.total());
            line.put("maiorRepeticao", stats.maxRepeated());
            line.put("consulta", stats.mostRepeated());
            line.put("limiteTotal", limits.total());
            line.put("limiteRepeticao", limits.repeated());
            writer.append(line);
        });
    }

    private void check(HttpServletRequest request, QueryRecorder.Stats stats) {
        MaxQueriesExtension.Limits limits = MaxQueriesExtension.current();
        // A repetição só pode ser apertada por um teste: afrouxar desligaria a detecção de N+1.
        int repeated = limits.repeated() != null ? Math.min(limits.repeated(), config.maxRepeated()) : config.maxRepeated();
        Integer total = limits.total() != null ? limits.total() : config.maxTotal();
        if (stats.maxRepeated() > repeated) {
            throw new AssertionError("N+1 em " + name(request) + ": a mesma consulta rodou " + stats.maxRepeated()
                    + " vezes (limite " + repeated + "): " + stats.mostRepeated());
        }
        if (total != null && stats.total() > total) {
            throw new AssertionError(name(request) + " fez " + stats.total() + " consultas (limite " + total + ").");
        }
    }

    private static String name(HttpServletRequest request) {
        Object pattern = request.getAttribute(PATTERN);
        return request.getMethod() + " " + (pattern != null ? pattern : request.getRequestURI());
    }
}
