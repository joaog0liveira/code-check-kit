class PedidoRepository {
    private static final String COLUNAS = "id, total";
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private org.slf4j.Logger log;

    Object buscar(String id) {
        log.info("senha e token nunca entram no log; pedido {}", id);
        return jdbc.queryForList("select * from pedido where id = ?", id);
    }

    Object listar() {
        return jdbc.queryForList("select " + "id, total " + "from pedido");
    }

    Object colunas() {
        return jdbc.queryForList("select " + COLUNAS + " from pedido");
    }
}
