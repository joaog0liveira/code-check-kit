public sealed class Servico(IDbConnection db)
{
    public int Total() => db.ExecuteScalar<int>("select count(*) from pedido");
}
