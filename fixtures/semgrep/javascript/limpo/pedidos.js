const colunas = "id, total";

export async function buscar(db, id) {
  await db.query("select * from pedido where id = ?", [id]);
  await db.query("select id, total " + "from pedido");
  await db.query(sql`select * from pedido where id = ${id}`);
  await prisma.$queryRaw`select * from pedido where id = ${id}`;
  await db.query(`select * from pedido`);
  cache.update("item " + id);
}

export function entrar(usuario) {
  console.log("entrada de " + usuario);
  logger.info("senha alterada");
}

const TABLE = "pedido";

export async function listar(db, ids) {
  const placeholders = ids.map(() => "?").join(",");
  await db.query(`select * from pedido where id in (${placeholders})`, ids);
  await db.query(`select * from ${TABLE} where id = ?`, ids);
  await db.query("select * from " + TABLE + " where id = ?", ids);
}
