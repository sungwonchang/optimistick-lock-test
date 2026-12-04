package lab.optlock.classic.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

/**
 * 선택적 보조 테이블({@code @SecondaryTable}) 변형 엔티티(T8). {@code @Version} 없음.
 */
@Entity
@Table(schema = "lab_classic", name = "classic_order_primary")
@SecondaryTable(
    schema = "lab_classic",
    name = "classic_order_detail",
    pkJoinColumns = @PrimaryKeyJoinColumn(name = "order_id")
)
public class SecondaryTableOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "field_a")
    private String fieldA;

    @Column(table = "classic_order_detail", name = "detail_note")
    private String detailNote;

    protected SecondaryTableOrder() {
    }

    public SecondaryTableOrder(String fieldA, String detailNote) {
        this.fieldA = fieldA;
        this.detailNote = detailNote;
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

    public String getDetailNote() {
        return detailNote;
    }

    public void setDetailNote(String detailNote) {
        this.detailNote = detailNote;
    }
}
