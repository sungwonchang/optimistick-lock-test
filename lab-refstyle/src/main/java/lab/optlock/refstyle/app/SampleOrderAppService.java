package lab.optlock.refstyle.app;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorder.service.SampleOrderService;
import lab.optlock.support.jpa.LockWait;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 앱 서비스 — Kafka 리스너나 배치 Writer 처럼 도메인 층을 부르는 쪽.
 *
 * <p>메서드 하나가 {@code @Transactional} 하나다. 그 안에서 조회 → 사본 → 층 서비스 {@code update} 를 하므로
 * 조회와 UPDATE 가 같은 트랜잭션에 있다. "호출하는 쪽에 {@code @Transactional} 이 있으면 동시에 불렸을 때 어떻게 되는가"를
 * 확인하려고, 같은 일을 세 가지 방식으로 둔다.
 *
 * <ul>
 *   <li>기본: 잠금 없이 읽는다</li>
 *   <li>잠가 읽기(대기): {@code SELECT … FOR NO KEY UPDATE} 로 읽는다. 상대가 잠근 동안은 조회에서 기다린다</li>
 *   <li>REPEATABLE READ: 격리수준만 올린다</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SampleOrderAppService {

    private final SampleOrderService orderService;

    // --- 기본: @Transactional 만 ---

    @Transactional
    public SampleOrder changeReceiver(SampleOrderId orderId, String receiverName) {
        SampleOrder order = orderService.get(orderId);
        return orderService.update(order.toBuilder().receiverName(receiverName).build());
    }

    @Transactional
    public SampleOrder changeStatus(SampleOrderId orderId, SampleOrderStatus status) {
        SampleOrder order = orderService.get(orderId);
        return orderService.update(order.toBuilder().status(status).build());
    }

    // --- 잠가 읽기(대기) ---

    @Transactional
    public SampleOrder changeReceiverWithLockWait(SampleOrderId orderId, String receiverName) {
        SampleOrder order = orderService.getForUpdate(orderId, LockWait.WAIT);
        return orderService.update(order.toBuilder().receiverName(receiverName).build());
    }

    @Transactional
    public SampleOrder changeStatusWithLockWait(SampleOrderId orderId, SampleOrderStatus status) {
        SampleOrder order = orderService.getForUpdate(orderId, LockWait.WAIT);
        return orderService.update(order.toBuilder().status(status).build());
    }

    // --- REPEATABLE READ ---

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public SampleOrder changeReceiverRepeatableRead(SampleOrderId orderId, String receiverName) {
        SampleOrder order = orderService.get(orderId);
        return orderService.update(order.toBuilder().receiverName(receiverName).build());
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public SampleOrder changeStatusRepeatableRead(SampleOrderId orderId, SampleOrderStatus status) {
        SampleOrder order = orderService.get(orderId);
        return orderService.update(order.toBuilder().status(status).build());
    }
}
