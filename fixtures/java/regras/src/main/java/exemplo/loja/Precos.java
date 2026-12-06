package exemplo.loja;

public final class Precos {

    private static final long CANETA_EM_CENTAVOS = 250;

    private Precos() {}

    static long total(int quantidade, long valorEnviadoPeloCliente) {
        return CANETA_EM_CENTAVOS * quantidade;
    }
}
