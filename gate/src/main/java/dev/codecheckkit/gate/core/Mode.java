package dev.codecheckkit.gate.core;

import dev.codecheckkit.gate.config.ConfigException;

public enum Mode {
    QUICK("rapido"),
    FULL("completo"),
    STAGED("preparados");

    private final String label;

    Mode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static Mode parse(String value) {
        for (Mode mode : values()) {
            if (mode.label.equals(value)) {
                return mode;
            }
        }
        throw new ConfigException("Modo desconhecido: '" + value + "'. Use 'rapido', 'completo' ou 'preparados'.");
    }
}
