package lab.optlock.refstyle.variant.dynamicupdate.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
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
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * <b>대조군(R9)</b> — 주문 마스터 엔티티 {@code SampleOrderEntity} 와 컬럼 · 애노테이션이 같고 {@link DynamicUpdate} 만 더했다.
 *
 * <p>참조 방식 그대로(키는 호출하는 쪽이 채움, {@code @Version} 없음, 연관관계 없음, 수정 가능한 컬럼에만 {@code @Setter}, 감사 컬럼 4개)이고,
 * UPDATE 가 전 컬럼이 아니라 변경 감지가 "바뀌었다"고 본 컬럼만 SET 한다는 점만 다르다.
 * "{@code @DynamicUpdate} 를 붙이면 참조 방식의 lost update 가 사라지는가"를 판정하는 데만 쓴다.
 */
@Entity
@Table(schema = "lab_ref", name = "sample_order_dynamic")
@DynamicUpdate
@EntityListeners(AuditingEntityListener.class)
@Getter
@Builder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
@FieldDefaults(level = AccessLevel.PRIVATE)
public class SampleOrderDynamicEntity {

    /** 주문 번호 — 저장 전에 호출하는 쪽이 채운다 */
    @Id
    @EqualsAndHashCode.Include
    @ToString.Include
    @Column(name = "order_no")
    String orderNo;

    /** 주문 상태 코드 */
    @Setter
    @Column(name = "status_code")
    String statusCode;

    /** 주문 일시 */
    @Column(name = "ordered_at")
    Instant orderedAt;

    /** 회원 번호 */
    @Column(name = "member_no")
    String memberNo;

    /** 수령인 이름 */
    @Setter
    @Column(name = "receiver_name")
    String receiverName;

    /** 배송 요청사항 */
    @Setter
    @Column(name = "delivery_memo")
    String deliveryMemo;

    /** 결제 총액 */
    @Setter
    @Column(name = "total_pay_amount")
    BigDecimal totalPayAmount;

    @CreatedDate
    @Column(name = "created_at", updatable = false)
    Instant createdAt;

    @CreatedBy
    @Column(name = "created_by", updatable = false)
    String createdBy;

    @LastModifiedDate
    @Column(name = "updated_at")
    Instant updatedAt;

    @LastModifiedBy
    @Column(name = "updated_by")
    String updatedBy;
}
