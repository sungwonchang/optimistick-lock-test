package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import org.hibernate.exception.LockAcquisitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Isolation;

import java.sql.BatchUpdateException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R7 — batch 의 격리수준을 REPEATABLE READ 로 올리면 PostgreSQL 이 갱신 충돌을 막는가.
 */
@LabTest
class R7RepeatableReadTest extends RefstyleRaceTestSupport {

    @Test
    @DisplayName("R7 batch 가 REPEATABLE READ 로 주문을 먼저 읽은 뒤 consumer 가 같은 행을 고쳐 커밋하면 batch 커밋의 UPDATE 가 직렬화 실패(40001)로 막히고 consumer 의 변경이 남는다")
    void repeatableRead_concurrentUpdate_serializationFailure() {
        SampleOrderId id = seedOrder("R7-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.begin("batch", Isolation.REPEATABLE_READ); TxActor consumer = actors.actor("consumer")) {
            // batch 의 첫 쿼리에서 스냅샷이 정해진다.
            SampleOrder batchModel = batch.call(() -> orderService.get(id));

            consumer.call(() -> orderService.update(orderService.get(id).toBuilder().receiverName("consumer-receiver").build()));
            Evidence.note("consumer update 커밋 뒤 행: %s", orderRow(id));

            batch.call(() -> orderService.update(batchModel.toBuilder().status(SampleOrderStatus.PREPARING).build()));
            Throwable thrown = Evidence.capture("batch 커밋 (REPEATABLE READ, 스냅샷 이후 고쳐진 행을 UPDATE)", batch::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                CannotAcquireLockException.class,
                LockAcquisitionException.class,
                BatchUpdateException.class,
                PSQL_EXCEPTION);
            assertThat(thrown).as("낙관적 락 예외 계열이 아니다").isNotInstanceOf(OptimisticLockingFailureException.class);
            assertThat(thrown).hasMessageContaining("could not serialize access due to concurrent update");
            assertThat(ExceptionChain.sqlState(thrown)).contains("40001");
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.receiverName()).isEqualTo("consumer-receiver");
        assertThat(row.status()).isEqualTo("PAID");
        assertThat(row.updatedBy()).isEqualTo("consumer");
    }
}
