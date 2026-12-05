package exemplo.loja;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

@Entity
public class Item {

    @Id
    @GeneratedValue
    private Long id;

    @ManyToOne
    private Pedido pedido;

    private String nome;

    protected Item() {}

    Item(Pedido pedido, String nome) {
        this.pedido = pedido;
        this.nome = nome;
    }

    String nome() {
        return nome;
    }
}
