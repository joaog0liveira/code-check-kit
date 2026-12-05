// Defeito proposital: usado nos testes do kit.
class PedidoRepository {
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    Object buscar(String id) {
        return jdbc.queryForList("select * from pedido where id = '" + id + "'");
    }
}
