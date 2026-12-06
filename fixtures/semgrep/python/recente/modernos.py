type Lista[T] = list[T]


class Caixa[T]:
    def pegar(self, itens: Lista[T]) -> T | None:
        match itens:
            case [primeiro, *_]:
                return primeiro
            case _:
                return None


def descrever(pedido):
    if (total := pedido["total"]) > 0:
        return f"total {pedido["total"]} e {total=}"
    try:
        enviar()
    except* ValueError as erro:
        raise RuntimeError from erro
