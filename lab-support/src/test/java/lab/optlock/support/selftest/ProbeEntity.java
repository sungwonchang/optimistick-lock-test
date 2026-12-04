package lab.optlock.support.selftest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 테스트 도구 확인용 엔티티. 키를 직접 넣고 {@code @Version} 이 없다. */
@Entity
@Table(schema = "lab_support", name = "probe")
public class ProbeEntity {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "note")
    private String note;

    protected ProbeEntity() {
    }

    public ProbeEntity(Long id, String note) {
        this.id = id;
        this.note = note;
    }

    public Long getId() {
        return id;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
