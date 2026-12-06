// Defeitos propositais: usados nos testes do kit.
package pedidos

func Buscar(ctx Context, db *sql.DB, id string) {
	db.Query("select * from pedido where id = '" + id + "'")
	db.QueryContext(ctx, fmt.Sprintf("delete from pedido where id = %s", id))
	consulta := fmt.Sprintf("select * from pedido where id = %s", id)
	db.Exec(consulta)
}

func Entrar(usuario string, senha string) {
	log.Printf("entrada de %s com %s", usuario, senha)
	slog.Warn("token recusado", "valor", sessao.Token)
}
