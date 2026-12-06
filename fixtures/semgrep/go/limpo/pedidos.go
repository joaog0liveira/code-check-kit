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

const TABLE = "pedido"

func Listar(db *sql.DB, ids []any) {
	db.Query(fmt.Sprintf("select * from pedido where id in (%s)", strings.Repeat("?,", len(ids))), ids...)
	db.Query(fmt.Sprintf("select * from pedido where id in (%s)", placeholders), ids...)
	db.Query("select * from " + TABLE + " where id = ?", ids...)
}
