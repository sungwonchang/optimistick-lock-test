package lab.optlock.refstyle.order.sampleorderline.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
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

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 주문 상품 (주문의 자식) — PK {@code (order_no, line_no)}.
 *
 * <p>테이블과 1:1 이고 다른 테이블과 JPA 연관관계를 맺지 않는다. {@code @Version} 없음.
 */
@Entity
@Table(schema = "lab_ref", name = "sample_order_line")
@EntityListeners(AuditingEntityListener.class)
@Getter
@Builder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
@FieldDefaults(level = AccessLevel.PRIVATE)
public class SampleOrderLineEntity {

    @EmbeddedId
    @EqualsAndHashCode.Include
    @ToString.Include
    SampleOrderLineEntityId id;

    /** 단품 번호 */
    @Column(name = "item_no")
    String itemNo;

    /** 주문 당시 상품명 */
    @Column(name = "item_name")
    String itemName;

    /** 주문 수량 */
    @Setter
    @Column(name = "quantity")
    Integer quantity;

    /** 판매가 */
    @Setter
    @Column(name = "sale_amount")
    BigDecimal saleAmount;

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
