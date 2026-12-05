package exemplo.loja;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import java.util.ArrayList;
import java.util.List;

@Entity
public class Pedido {

    @Id
    @GeneratedValue
    private Long id;

    @OneToMany(mappedBy = "pedido", cascade = CascadeType.ALL)
    private final List<Item> itens = new ArrayList<>();

    void adicionar(String nome) {
        itens.add(new Item(this, nome));
    }

    Long id() {
        return id;
    }

    List<Item> itens() {
        return itens;
    }
}
