package lab.optlock.refstyle.order.sampleorder.model;

import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 주문 애그리거트 루트 모델.
 *
 * <p>값만 든 불변 모델이고 JPA 를 모른다. 값을 바꿀 때는 {@link #toBuilder()} 로 사본을 만든다.
 * 층 서비스가 돌려주는 모델의 {@code lines} 는 비어 있고, 조립은 도메인 서비스가 한다.
 */
@Getter
@Builder(toBuilder = true)
public class SampleOrder {

    private final SampleOrderId id;

    private final SampleOrderStatus status;

    private final Instant orderedAt;

    private final String memberNo;

    private final String receiverName;

    private final String deliveryMemo;

    private final BigDecimal totalPayAmount;

    private final List<SampleOrderLine> lines;

    private final Instant createdAt;

    private final String createdBy;

    private final Instant updatedAt;

    private final String updatedBy;
}
