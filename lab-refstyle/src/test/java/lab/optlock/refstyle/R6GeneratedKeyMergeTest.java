package lab.optlock.refstyle;

import lab.optlock.refstyle.memo.entity.SampleMemoEntity;
import lab.optlock.refstyle.memo.model.SampleMemo;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import org.hibernate.StaleObjectStateException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R6 — 생성형 키(IDENTITY) 메모(옛 모양)와 merge. 대조군으로 키를 직접 넣는 주문을 같은 각본에 넣는다.
 */
@LabTest
class R6GeneratedKeyMergeTest extends RefstyleRaceTestSupport {

    @Test
    @DisplayName("R6-a 지워진 메모의 id 가 채워진 모델로 create(= detached 엔티티 save → merge)하면 @Version 이 없어도 낙관적 락 예외가 난다")
    void a_createWithDeletedGeneratedId_throwsOptimisticLockFailure() {
        Long id = seedMemo("seed-title");

        try (TxActor batch = actors.actor("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleMemo model = batch.call(() -> memoService.get(id));
            consumer.run(() -> memoService.delete(id));

            Throwable thrown = Evidence.capture("batch memoService.create (지워진 id 를 든 모델)",
                () -> batch.call(() -> memoService.create(model.toBuilder().title("batch-title").build())));

            // 처리 건수 0(R3 등)과 달리 SQL 을 보내기 전 merge 단계에서 난다 — 체인에 StaleStateException 이 없고 메시지도 다르다.
            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class);
            assertThat(thrown).hasMessage("Row was already updated or deleted by another transaction for entity ["
                + SampleMemoEntity.class.getName() + " with id '" + id + "']");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
        }

        assertThat(memoCount()).as("INSERT 하지 않았다").isZero();
        assertThat(sqlOf("batch", "insert")).isEmpty();
        assertThat(sqlOf("batch", "update")).isEmpty();
        assertThat(sqlOf("batch", "select")).as("get 의 조회 뒤에 merge 가 id 로 다시 조회해 행이 없음을 확인했다").hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("R6-b batch 가 메모 update(get → 덮어쓰기 → save)를 커밋 전에 consumer 가 그 메모를 지우고 커밋하면 batch 커밋의 UPDATE 가 0 건 처리로 낙관적 락 예외가 난다")
    void b_memoUpdateRacesWithDelete_updateCountZero() {
        Long id = seedMemo("seed-title");

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleMemo model = batch.call(() -> memoService.get(id));
            batch.call(() -> memoService.update(model.toBuilder().title("batch-title").build()));

            consumer.run(() -> memoService.delete(id));

            Throwable thrown = Evidence.capture("batch 커밋 (지워진 메모를 UPDATE)", batch::commit);
            assertRowCountZero(thrown, true, SampleMemoEntity.class, id, "update lab_ref.sample_memo set");
        }

        assertThat(memoCount()).isZero();
    }

    @Test
    @DisplayName("R6-c 대조: 키를 직접 넣는 주문은 지워진 키로 create 하면 예외 없이 다시 INSERT 된다")
    void c_assignedKeyOrder_createAfterDelete_insertsAgain() {
        SampleOrderId id = seedOrder("R6C-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.actor("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleOrder model = batch.call(() -> orderService.get(id));
            consumer.run(() -> orderService.delete(id));

            batch.call(() -> orderService.create(model.toBuilder().receiverName("batch-receiver").build()));
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row).isNotNull();
        assertThat(row.receiverName()).isEqualTo("batch-receiver");
        assertThat(row.createdBy()).as("새로 INSERT 된 행이다").isEqualTo("batch");
        List<String> batchSql = Evidence.sqlOf("batch");
        assertThat(batchSql).last().satisfies(sql -> assertThat(sql).startsWith("insert into lab_ref.sample_order "));
        assertThat(sqlOf("batch", "update")).isEmpty();
    }
}
