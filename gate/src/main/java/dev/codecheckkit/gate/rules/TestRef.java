package dev.codecheckkit.gate.rules;

/** Um teste citado por uma regra. {@code literal} é a forma entre aspas, em que o nome precisa ser idêntico. */
public record TestRef(String type, String name, boolean literal) {

    @Override
    public String toString() {
        String text = type + "#" + name;
        return literal ? "\"" + text + "\"" : text;
    }
}
