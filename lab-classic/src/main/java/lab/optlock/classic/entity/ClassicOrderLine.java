package lab.optlock.classic.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * {@link ClassicOrder} 의 자식 엔티티. {@code @Version} 없음, 생성형 {@code @Id}(IDENTITY).
 */
@Entity
@Table(schema = "lab_classic", name = "classic_order_line")
public class ClassicOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private ClassicOrder order;

    @Column(name = "line_value")
    private String lineValue;

    protected ClassicOrderLine() {
    }

    public ClassicOrderLine(ClassicOrder order, String lineValue) {
        this.order = order;
        this.lineValue = lineValue;
    }

    public Long getId() {
        return id;
    }

    public ClassicOrder getOrder() {
        return order;
    }

    public String getLineValue() {
        return lineValue;
    }

    public void setLineValue(String lineValue) {
        this.lineValue = lineValue;
    }
}
