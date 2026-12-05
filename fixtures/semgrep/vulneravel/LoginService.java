// Defeito proposital: usado nos testes do kit.
class LoginService {
    private org.slf4j.Logger log;

    void entrar(String usuario, String senha) {
        log.info("entrada de " + usuario + " com " + senha);
    }
}
