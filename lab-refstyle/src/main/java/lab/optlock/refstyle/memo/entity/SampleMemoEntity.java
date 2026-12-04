package lab.optlock.refstyle.memo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;

/**
 * 메모 — 키를 DB identity 로 채번하는 예외 사례(참조 프로젝트의 옛 모양).
 *
 * <p>주문 쪽과 달리 생성형 {@code @Id} 다. {@code @Version} 은 없다.
 */
@Entity
@Table(schema = "lab_ref", name = "sample_memo")
@EntityListeners(AuditingEntityListener.class)
@Getter
@Builder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
@FieldDefaults(level = AccessLevel.PRIVATE)
public class SampleMemoEntity {

    /** 일련번호 — DB identity */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    @ToString.Include
    @Column(name = "id")
    Long id;

    /** 작성자 번호 */
    @Column(name = "owner_no")
    String ownerNo;

    /** 제목 */
    @Setter
    @Column(name = "title")
    String title;

    @CreatedBy
    @LastModifiedBy
    @Column(name = "updated_by")
    String updatedBy;

    @CreatedDate
    @LastModifiedDate
    @Column(name = "updated_at")
    Instant updatedAt;
}
