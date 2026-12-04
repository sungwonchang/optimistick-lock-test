package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2 — 같은 주문 행을 도메인 서비스로 고친다. 도메인 서비스는 {@code getForUpdate}(FOR NO KEY UPDATE NOWAIT)로 잠가 읽는다.
 */
@LabTest
class R2DomainServiceLockedUpdateTest extends RefstyleRaceTestSupport {

    @Test
    @DisplayName("R2-a consumer 가 잠가 읽고 커밋하기 전에 batch 가 도메인 서비스를 부르면 기다리지 않고 바로 잠금 실패(55P03)하고, consumer 커밋 뒤 다시 부르면 consumer 의 변경을 보존한 채 성공한다")
    void a_domainServiceNowait_failsFastThenSucceedsWithoutLostUpdate() {
        SampleOrderId id = seedOrder("R2A-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            // consumer: 바깥 트랜잭션에서 수령인 변경 → 행 잠금(FOR NO KEY UPDATE)을 쥔 채 커밋하지 않는다.
            consumer.call(() -> domainService.changeReceiver(id, "consumer-receiver"));

            long started = System.nanoTime();
            Throwable thrown = Evidence.capture("batch markAsShipped (consumer 가 행을 잠근 채 커밋 전)",
                () -> batch.call(() -> domainService.markAsShipped(id)));
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            Evidence.note("batch 가 실패하기까지 %d ms, 그 시점 consumer 트랜잭션은 열려 있음=%s", elapsedMillis, consumer.isActive());

            assertThat(consumer.isActive()).as("consumer 가 커밋하기 전에 batch 가 끝났다(기다리지 않았다)").isTrue();
            // CannotAcquireLockException(PessimisticLockingFailureException 하위) ← org.hibernate.exception.LockTimeoutException ← PSQLException(55P03)
            assertNowaitLockFailure(thrown);
            assertThat(sqlOf("batch", "select")).anyMatch(sql -> sql.endsWith("for no key update of soe1_0 nowait"));

            // consumer 커밋 뒤 batch 가 다시 부르면 최신 행을 잠가 읽고 성공한다.
            consumer.commit();
            SampleOrder shipped = batch.call(() -> domainService.markAsShipped(id));
            Evidence.note("batch 재호출 결과 모델: 상태=%s, 수령인=%s", shipped.getStatus(), shipped.getReceiverName());
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("SHIPPED");
        assertThat(row.receiverName()).as("consumer 의 변경이 보존됐다(lost update 없음)").isEqualTo("consumer-receiver");
        assertThat(row.updatedBy()).isEqualTo("batch");
    }

    @Test
    @DisplayName("R2-b consumer 가 도메인 서비스로 행을 잠근 동안 batch 가 층 서비스 update 를 부르면 잠금을 건너뛰어 조회는 되고 UPDATE 만 기다렸다가 성공해 consumer 의 변경을 덮어쓴다")
    void b_layerServiceBypassesLock_waitsThenOverwrites() {
        SampleOrderId id = seedOrder("R2B-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            consumer.call(() -> domainService.changeReceiver(id, "consumer-receiver"));

            // batch: 층 서비스로 조회(잠금 없는 SELECT 라 기다리지 않는다) → 상태만 바꾼 사본으로 update.
            SampleOrder batchModel = batch.call(() -> orderService.get(id));
            Evidence.note("batch 가 받은 모델: 수령인=%s (consumer 의 변경은 아직 커밋 전이라 안 보인다)", batchModel.getReceiverName());
            PendingStep<SampleOrder> batchUpdate = batch.start(
                () -> orderService.update(batchModel.toBuilder().status(SampleOrderStatus.PREPARING).build()));

            // 서비스 트랜잭션의 커밋(UPDATE)이 consumer 의 FOR NO KEY UPDATE 잠금을 기다린다.
            batchUpdate.awaitBlockedBy(consumer);

            consumer.commit();
            batchUpdate.await();   // 예외 없이 끝난다
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("PREPARING");
        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 batch 의 옛 값으로 덮였다").isEqualTo(SEED_RECEIVER);
        assertThat(row.updatedBy()).isEqualTo("batch");
        assertThat(sqlOf("batch", "select")).noneMatch(sql -> sql.contains("for "));
        assertThat(sqlOf("batch", "update")).singleElement().satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
    }
}
