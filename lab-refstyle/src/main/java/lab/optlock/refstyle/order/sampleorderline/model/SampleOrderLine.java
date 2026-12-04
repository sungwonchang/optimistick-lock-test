package lab.optlock.refstyle.order.sampleorderline.model;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 주문 상품 모델. 불변이고 JPA 를 모른다. 키는 평평한 필드({@code orderNo}, {@code lineNo})로 갖는다.
 */
@Builder(toBuilder = true)
public record SampleOrderLine(
    String orderNo,
    Long lineNo,
    String itemNo,
    String itemName,
    Integer quantity,
    BigDecimal saleAmount,
    Instant createdAt,
    String createdBy,
    Instant updatedAt,
    String updatedBy
) {
}
