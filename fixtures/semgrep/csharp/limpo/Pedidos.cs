class Pedidos
{
    private const string Colunas = "id, total";

    void Buscar(IDbConnection db, int id)
    {
        db.Query("select * from pedido where id = @id", new { id });
        db.Query("select id, total " + "from pedido");
        context.Pedidos.FromSqlInterpolated($"select * from pedido where id = {id}");
        context.Pedidos.FromSql($"select * from pedido where id = {id}");
        context.Database.ExecuteSqlInterpolated($"delete from pedido where id = {id}");
        db.Execute($"delete from pedido where id = 1");
        fila.Update("item " + id);
    }

    void Entrar(string usuario)
    {
        _logger.LogInformation("entrada de {Usuario}", usuario);
        _logger.LogInformation("senha alterada");
    }
}
