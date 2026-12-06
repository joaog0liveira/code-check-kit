function total(preco, quantidade) {
  if (preco < 0) {
    throw new RangeError("preço negativo");
  }
  return preco * quantidade;
}

module.exports = { total };
