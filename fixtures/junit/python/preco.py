def total(preco, quantidade):
    if preco < 0:
        raise ValueError("preço negativo")
    return preco * quantidade
