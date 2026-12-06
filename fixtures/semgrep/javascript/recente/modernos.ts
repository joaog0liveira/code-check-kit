import dados from "./dados.json" with { type: "json" };

const rotas = { inicio: "/" } as const satisfies Record<string, string>;

@Controller("pedidos")
export class PedidoController {
  #total = 0;

  constructor(private readonly servico: PedidoServico) {}

  @Get(":id")
  async buscar<const T extends string>(@Param("id") id: T): Promise<T> {
    using recurso = this.servico.abrir();
    this.#total ||= dados?.total ?? 0;
    return id;
  }
}

export const Lista = ({ itens }: { itens: string[] }) => itens.at(-1);
