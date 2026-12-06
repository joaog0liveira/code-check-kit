// Defeitos propositais: usados nos testes do kit.
class Pedidos
{
    void Buscar(IDbConnection db, string id)
    {
        db.Query("select * from pedido where id = '" + id + "'");
        db.ExecuteAsync($"delete from pedido where id = {id}");
        var comando = new SqlCommand("select * from pedido where id = " + id);
        comando.CommandText = $"update pedido set pago = 1 where id = {id}";
        var consulta = $"select * from pedido where id = {id}";
        context.Pedidos.FromSqlRaw(consulta);
    }

    void Entrar(string usuario, string senha)
    {
        _logger.LogInformation("entrada de {Usuario} com {Senha}", usuario, senha);
        Log.Warning($"token recusado: {token}");
    }
}
