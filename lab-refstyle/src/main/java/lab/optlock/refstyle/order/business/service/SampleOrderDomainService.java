package lab.optlock.refstyle.order.business.service;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorder.service.SampleOrderService;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.refstyle.order.sampleorderline.service.SampleOrderLineService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 주문 애그리거트 도메인 서비스 (주문 + 주문 상품).
 *
 * <p>규칙(상태 전이)과 잠금을 갖는다. 테이블에는 각 층의 서비스로만 접근한다.
 * 수정은 <b>잠가 읽기(getForUpdate, NOWAIT) → 규칙 확인 → 사본(toBuilder) → 층 서비스 update</b> 순서다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SampleOrderDomainService {

    /** 수령인을 바꿀 수 있는 상태 */
    private static final Set<SampleOrderStatus> RECEIVER_CHANGEABLE =
        EnumSet.of(SampleOrderStatus.ORDERED, SampleOrderStatus.PAID);

    /** 취소할 수 있는 상태 */
    private static final Set<SampleOrderStatus> CANCELLABLE =
        EnumSet.of(SampleOrderStatus.ORDERED, SampleOrderStatus.PAID, SampleOrderStatus.PREPARING);

    /** 배송중으로 전이할 수 있는 상태 */
    private static final Set<SampleOrderStatus> SHIPPABLE =
        EnumSet.of(SampleOrderStatus.PAID, SampleOrderStatus.PREPARING);

    private final SampleOrderService orderService;
    private final SampleOrderLineService lineService;

    /**
     * 주문 조회 — 상품까지 조립한 애그리거트를 돌려준다.
     */
    public SampleOrder get(SampleOrderId orderId) {
        return assemble(orderService.get(orderId));
    }

    /**
     * 주문 생성. 순번과 금액을 채운 뒤 부모 → 자식 순서로 저장한다.
     */
    @Transactional
    public SampleOrderId place(SampleOrderId orderId, String memberNo, String receiverName, List<SampleOrderLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("최소 1개 이상의 주문 상품이 있어야 한다");
        }

        List<SampleOrderLine> numbered = new ArrayList<>(lines.size());
        for (SampleOrderLine line : lines) {
            numbered.add(line.toBuilder().orderNo(orderId.value()).lineNo(numbered.size() + 1L).build());
        }
        BigDecimal total = numbered.stream()
            .map(line -> line.saleAmount().multiply(BigDecimal.valueOf(line.quantity())))
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        orderService.create(SampleOrder.builder()
            .id(orderId)
            .status(SampleOrderStatus.ORDERED)
            .orderedAt(Instant.now())
            .memberNo(memberNo)
            .receiverName(receiverName)
            .totalPayAmount(total)
            .build());
        lineService.createAll(numbered);

        return orderId;
    }

    /**
     * 수령인 변경. 출고 준비가 시작된 뒤에는 막는다.
     */
    @Transactional
    public SampleOrder changeReceiver(SampleOrderId orderId, String receiverName) {
        SampleOrder order = orderService.getForUpdate(orderId);
        checkStatus(order.getStatus(), RECEIVER_CHANGEABLE, "수령인을 바꿀 수 없는 상태다");

        return assemble(orderService.update(order.toBuilder().receiverName(receiverName).build()));
    }

    /**
     * 주문 취소.
     */
    @Transactional
    public SampleOrder cancel(SampleOrderId orderId) {
        return transit(orderId, CANCELLABLE, SampleOrderStatus.CANCELLED, "취소할 수 없는 상태다");
    }

    /**
     * 출고 통보 수신 — 배송중으로 전이.
     */
    @Transactional
    public SampleOrder markAsShipped(SampleOrderId orderId) {
        return transit(orderId, SHIPPABLE, SampleOrderStatus.SHIPPED, "배송중으로 바꿀 수 없는 상태다");
    }

    /**
     * 주문 삭제. 자식(주문 상품) → 부모(주문) 순서로 지운다.
     */
    @Transactional
    public void delete(SampleOrderId orderId) {
        lineService.deleteAllByOrderNo(orderId.value());
        orderService.delete(orderId);
    }

    /**
     * 상태 전이 공통 흐름. 행을 잠가 읽고 → 현재 상태가 {@code from} 에 있는지 확인한 뒤 → 상태만 바꾼 사본으로 수정한다.
     */
    private SampleOrder transit(SampleOrderId orderId, Set<SampleOrderStatus> from, SampleOrderStatus to, String message) {
        SampleOrder order = orderService.getForUpdate(orderId);
        checkStatus(order.getStatus(), from, message);

        return assemble(orderService.update(order.toBuilder().status(to).build()));
    }

    private static void checkStatus(SampleOrderStatus current, Set<SampleOrderStatus> allowed, String message) {
        if (!allowed.contains(current)) {
            throw new IllegalStateException(message + " (현재 상태: " + current + ")");
        }
    }

    private SampleOrder assemble(SampleOrder order) {
        return order.toBuilder().lines(lineService.getAllByOrderNo(order.getId().value())).build();
    }
}
