// Defeitos propositais: usados nos testes do kit.
export async function buscar(db: any, id: string) {
  await db.query("select * from pedido where id = '" + id + "'");
  await db.query(`delete from pedido where id = ${id}`);
  const consulta = `select * from pedido where id = ${id}`;
  await db.execute(consulta);
  await prisma.$queryRawUnsafe("select * from pedido where id = " + id);
}

export function entrar(usuario: string, senha: string) {
  console.log("entrada de " + usuario + " com " + senha);
  logger.warn(`token recusado: ${user.token}`);
}
