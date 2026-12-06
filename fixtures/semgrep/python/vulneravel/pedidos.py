# Defeitos propositais: usados nos testes do kit.
def buscar(cursor, sessao, pedido):
    cursor.execute("select * from pedido where id = '" + pedido + "'")
    cursor.execute(f"delete from pedido where id = {pedido}")
    cursor.execute("select * from pedido where id = %s" % pedido)
    cursor.execute("select * from pedido where id = {}".format(pedido))
    consulta = f"select * from pedido where id = {pedido}"
    sessao.execute(text(consulta))


def entrar(usuario, senha):
    logging.info("entrada de %s com %s", usuario, senha)
    logger.warning(f"token recusado: {usuario.token}")
