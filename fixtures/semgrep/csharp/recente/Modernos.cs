namespace Loja.Api;

public record Pedido(int Id, decimal Total);

public record struct Linha(int Id);

public sealed class PedidoServico
{
    private readonly List<int> _ids = [1, 2, 3];
    private ILogger<PedidoServico> logger = null!;

    public required string Nome { get; init; }

    public string Descrever(Pedido pedido) => pedido switch
    {
        { Total: > 100 } => "grande",
        { Total: > 0 and <= 100 } => "pequeno",
        _ => """
             vazio
             """,
    };

    public int[] Todos() => [.. _ids, 4];

    public void Registrar(object? valor)
    {
        if (valor is not null) logger.LogInformation("valor {Valor}", valor);
    }
}
