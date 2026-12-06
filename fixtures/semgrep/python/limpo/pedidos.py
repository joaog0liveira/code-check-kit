def buscar(cursor, pedido):
    cursor.execute("select * from pedido where id = %s", (pedido,))
    cursor.execute("select id, total " + "from pedido")
    cursor.execute(f"select * from pedido")
    sessao.execute(text("select * from pedido where id = :id"), {"id": pedido})
    cache.update("item " + pedido)


def entrar(usuario):
    logging.info("entrada de %s", usuario)
    logger.info("senha alterada")
