package pedidos

func Buscar(ctx Context, db *sql.DB, id string) {
	db.Query("select * from pedido where id = $1", id)
	db.QueryContext(ctx, "select id, total " + "from pedido")
	db.Exec(fmt.Sprintf("select * from pedido"))
	cache.Exec("item " + id)
}

func Entrar(usuario string) {
	log.Printf("entrada de %s", usuario)
	slog.Info("senha alterada")
}
