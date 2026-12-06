public sealed class Servico(IDbConnection db)
{
    public object Buscar(string id) => db.Query("select * from pedido where id = " + id);
}
