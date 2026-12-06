// Defeitos propositais: usados nos testes do kit.
class Comandos
{
    void Criar(SqlConnection conexao, string nome)
    {
        var consulta = "select * from cliente where nome = '" + nome + "'";
        using var comando = new SqlCommand(consulta, conexao);
    }

    void Trocar(SqlCommand comando, string id)
    {
        string consulta = $"delete from cliente where id = {id}";
        comando.CommandText = consulta;
    }

    async Task Buscar(SqlConnection conexao, string id)
    {
        var consulta = $"select * from cliente where id = {id}";
        var clientes = await conexao.QueryAsync<Cliente>(consulta);
    }
}
