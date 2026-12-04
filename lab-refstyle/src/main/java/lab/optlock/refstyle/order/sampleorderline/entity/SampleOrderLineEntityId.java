package lab.optlock.refstyle.order.sampleorderline.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.FieldDefaults;

import java.io.Serializable;

/** {@link SampleOrderLineEntity} 복합 PK — {@code (order_no, line_no)}. */
@Embeddable
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@EqualsAndHashCode
@ToString
@FieldDefaults(level = AccessLevel.PRIVATE)
public class SampleOrderLineEntityId implements Serializable {

    /** 주문 번호 — 상위 주문을 값으로만 가리킨다 */
    @Column(name = "order_no")
    String orderNo;

    /** 주문 상품 순번 */
    @Column(name = "line_no")
    Long lineNo;
}
