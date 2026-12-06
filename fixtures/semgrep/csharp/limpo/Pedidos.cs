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

class Tabelas
{
    private const string TABLE = "pedido";

    void Listar(IDbConnection db, int[] ids)
    {
        var placeholders = string.Join(",", ids.Select((_, i) => "@p" + i));
        db.Query($"select * from pedido where id in ({placeholders})", ids);
        db.Query($"select * from {TABLE}");
        db.Query("select * from " + TABLE + " where id = @id", ids);
        var consulta = "select * from pedido where id = @id";
        using var comando = new SqlCommand(consulta, conexao);
        comando.CommandText = consulta;
    }
}
