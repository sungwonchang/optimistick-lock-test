package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntity;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntityId;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectRetrievalFailureException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R8 — 0 건 처리로 낙관적 락 예외를 받은 뒤 같은 호출을 새 트랜잭션에서 다시 부르면 무엇이 나는가.
 *
 * <p>낙관적 락 예외를 "재시도"로 처리할 때(예: 재시도 어노테이션이 바깥 트랜잭션 메서드를 다시 부르는 경우) 실제로 일어나는 일을 보인다.
 * 행이 지워져서 난 예외라 재시도는 충돌을 풀지 못하고 조회 실패로 바뀐다.
 */
@LabTest
class R8RetryAfterStaleTest extends RefstyleRaceTestSupport {

    @Test
    @DisplayName("R8(R3-a 재시도) 주문 update 가 0 건 처리로 실패한 뒤 새 트랜잭션에서 같은 update 를 다시 부르면 조회 단계에서 ObjectRetrievalFailureException 이 난다")
    void orderUpdate_retryAfterRowCountZero_failsOnRead() {
        SampleOrderId id = seedOrder("R8O-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleOrder model = batch.call(() -> orderService.get(id));
            SampleOrder changed = model.toBuilder().status(SampleOrderStatus.PREPARING).build();
            batch.call(() -> orderService.update(changed));
            consumer.run(() -> orderService.delete(id));

            Throwable first = Evidence.capture("1 차: batch 커밋", batch::commit);
            assertRowCountZero(first, true, SampleOrderEntity.class, id.value(), "update lab_ref.sample_order set");

            // 재시도: 바깥 트랜잭션을 새로 열고 같은 호출을 한 번 더 한다.
            batch.begin();
            Throwable retry = Evidence.capture("2 차(재시도): 새 트랜잭션에서 같은 orderService.update",
                () -> batch.call(() -> orderService.update(changed)));
            batch.rollback();

            assertThat(ExceptionChain.typesOf(retry)).containsExactly(ObjectRetrievalFailureException.class);
            assertThat(retry).hasMessage("Object of class [" + SampleOrderEntity.class.getName() + "] with identifier [" + id.value() + "]: not found");
        }

        assertThat(orderRow(id)).isNull();
    }

    @Test
    @DisplayName("R8(R4-a 재시도) 주문 상품 update 가 0 건 처리로 실패한 뒤 새 트랜잭션에서 같은 update 를 다시 부르면 조회 단계에서 ObjectRetrievalFailureException 이 난다")
    void lineUpdate_retryAfterRowCountZero_failsOnRead() {
        String orderNo = "R8L-0001";
        seedOrder(orderNo, SampleOrderStatus.PAID);
        seedLines(orderNo, 1L, 2L);
        SampleOrderLineEntityId lineId = new SampleOrderLineEntityId(orderNo, 1L);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleOrderLine line = batch.call(() -> lineService.get(orderNo, 1L));
            SampleOrderLine changed = line.toBuilder().quantity(5).build();
            batch.call(() -> lineService.update(changed));
            consumer.run(() -> lineService.deleteAllByOrderNo(orderNo));

            Throwable first = Evidence.capture("1 차: batch 커밋", batch::commit);
            assertRowCountZero(first, true, SampleOrderLineEntity.class, lineId, "update lab_ref.sample_order_line set");

            batch.begin();
            Throwable retry = Evidence.capture("2 차(재시도): 새 트랜잭션에서 같은 lineService.update",
                () -> batch.call(() -> lineService.update(changed)));
            batch.rollback();

            assertThat(ExceptionChain.typesOf(retry)).containsExactly(ObjectRetrievalFailureException.class);
            assertThat(retry).hasMessage("Object of class [" + SampleOrderLineEntity.class.getName() + "] with identifier [" + lineId + "]: not found");
        }

        assertThat(lineNosOf(orderNo)).isEmpty();
    }
}
