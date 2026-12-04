package lab.optlock.classic.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 키를 직접 넣는(생성형 아님) 엔티티(T5-c 대조군). {@code @Version} 없음.
 */
@Entity
@Table(schema = "lab_classic", name = "classic_order_assigned_id")
public class AssignedIdOrder {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "field_a")
    private String fieldA;

    @Column(name = "field_b")
    private String fieldB;

    protected AssignedIdOrder() {
    }

    public AssignedIdOrder(Long id, String fieldA, String fieldB) {
        this.id = id;
        this.fieldA = fieldA;
        this.fieldB = fieldB;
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
}
