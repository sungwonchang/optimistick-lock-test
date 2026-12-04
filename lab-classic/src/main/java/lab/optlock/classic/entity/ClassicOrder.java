package lab.optlock.classic.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

/**
 * 기본 검증용 주문 엔티티. {@code @Version} 없음, 생성형 {@code @Id}(IDENTITY).
 */
@Entity
@Table(schema = "lab_classic", name = "classic_order")
public class ClassicOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "field_a")
    private String fieldA;

    @Column(name = "field_b")
    private String fieldB;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ClassicOrderLine> lines = new ArrayList<>();

    protected ClassicOrder() {
    }

    public ClassicOrder(String fieldA, String fieldB) {
        this.fieldA = fieldA;
        this.fieldB = fieldB;
    }

    /** merge 경로 검증(T5)을 위해 id 가 채워진 detached 인스턴스를 만든다. */
    public static ClassicOrder detached(Long id, String fieldA, String fieldB) {
        ClassicOrder order = new ClassicOrder(fieldA, fieldB);
        order.id = id;
        return order;
    }

    public Long getId() {
        return id;
    }

    public String getFieldA() {
        return fieldA;
    }

    public void setFieldA(String fieldA) {
        this.fieldA = fieldA;
    }

    public String getFieldB() {
        return fieldB;
    }

    public void setFieldB(String fieldB) {
        this.fieldB = fieldB;
    }

    public List<ClassicOrderLine> getLines() {
        return lines;
    }

    public ClassicOrderLine addLine(String lineValue) {
        ClassicOrderLine line = new ClassicOrderLine(this, lineValue);
        lines.add(line);
        return line;
    }

    public void removeLine(ClassicOrderLine line) {
        lines.remove(line);
    }
}
