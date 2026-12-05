package dev.codecheckkit.annotations;

import java.util.Optional;

/** Regras estáticas do kit, usadas pela biblioteca e pelo gate. */
public enum RuleId {
    ENDPOINT_AUTHORIZATION("endpoint-sem-autorizacao"),
    ENTITY_EXPOSURE("entidade-no-controller"),
    CONTROLLER_REPOSITORY("controller-acessa-repository"),
    FIELD_INJECTION("injecao-por-campo"),
    IGNORED_BY_PROXY("anotacao-ignorada-pelo-proxy"),
    SELF_INVOCATION("chamada-interna-ignora-proxy"),
    DIRECT_INSTANTIATION("instancia-com-new");

    private final String id;

    RuleId(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static Optional<RuleId> byId(String id) {
        for (RuleId rule : values()) {
            if (rule.id.equals(id)) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }
}
