package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectRetrievalFailureException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R3 — 주문 행에서 수정({@code orderService.update})과 삭제({@code orderService.delete})가 부딪힌다.
 *
 * <p>배치 크기별 하위 클래스가 같은 각본을 돌린다. 배치 크기에 따라 달라지는 단언은 {@link #jdbcBatching()} 으로 가른다.
 */
abstract class R3OrderUpdateDeleteRaceScenarios extends RefstyleRaceTestSupport {

    /** 이 하위 클래스의 컨텍스트가 JDBC 배치(1000)를 쓰면 true, 배치를 끄면 false. */
    protected abstract boolean jdbcBatching();

    @Test
    @DisplayName("R3-a batch 가 조회 · 수정만 해 둔 주문을 consumer 가 지우고 커밋하면 batch 의 커밋(UPDATE 0 건)이 낙관적 락 예외로 실패한다")
    void a_pendingUpdate_thenDeleteCommitted_updateCountZero() {
        SampleOrderId id = seedOrder("R3A-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            // batch: 바깥 트랜잭션에서 조회 → 상태만 바꾼 사본으로 update(엔티티만 바뀌고 UPDATE 는 아직 안 나간다).
            SampleOrder model = batch.call(() -> orderService.get(id));
            batch.call(() -> orderService.update(model.toBuilder().status(SampleOrderStatus.PREPARING).build()));

            // consumer: 서비스 트랜잭션으로 삭제 · 커밋.
            consumer.run(() -> orderService.delete(id));
            Evidence.note("consumer 삭제 커밋 뒤 주문 행: %s", orderRow(id));

            Throwable thrown = Evidence.capture("batch 커밋 (지워진 행을 UPDATE)", batch::commit);
            assertStaleOrderUpdate(thrown, id);
        }

        assertThat(orderRow(id)).isNull();
        assertThat(sqlOf("batch", "update")).singleElement().satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
    }

    @Test
    @DisplayName("R3-b consumer 의 DELETE 가 커밋 전이면 batch 의 UPDATE 는 그 잠금을 기다리고, consumer 커밋 뒤 0 건 처리로 낙관적 락 예외가 난다")
    void b_updateWaitsOnUncommittedDelete_thenUpdateCountZero() {
        SampleOrderId id = seedOrder("R3B-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.begin("consumer")) {
            SampleOrder model = batch.call(() -> orderService.get(id));
            batch.call(() -> orderService.update(model.toBuilder().status(SampleOrderStatus.PREPARING).build()));

            consumer.run(() -> orderService.delete(id));
            consumer.flush();                                    // DELETE 가 나가고 행 잠금을 쥔다

            PendingStep<Void> batchCommit = batch.startCommit(); // UPDATE 가 그 잠금을 기다린다
            batchCommit.awaitBlockedBy(consumer);

            consumer.commit();
            Throwable thrown = batchCommit.awaitFailure("batch 커밋 (기다린 뒤 지워진 행을 UPDATE)");
            assertStaleOrderUpdate(thrown, id);
        }

        assertThat(orderRow(id)).isNull();
    }

    @Test
    @DisplayName("R3-c consumer 의 삭제가 커밋된 뒤 batch 가 update 를 부르면 조회 단계에서 ObjectRetrievalFailureException 이 난다(낙관적 락 예외가 아니다)")
    void c_updateAfterDeleteCommitted_failsOnRead() {
        SampleOrderId id = seedOrder("R3C-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.actor("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleOrder model = batch.call(() -> orderService.get(id));
            consumer.run(() -> orderService.delete(id));

            Throwable thrown = Evidence.capture("batch update (이미 지워진 주문)",
                () -> batch.call(() -> orderService.update(model.toBuilder().status(SampleOrderStatus.PREPARING).build())));

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(ObjectRetrievalFailureException.class);
            assertThat(thrown).hasMessageContaining("with identifier [R3C-0001]: not found");
        }

        assertThat(sqlOf("batch", "update")).isEmpty();
    }

    @Test
    @DisplayName("R3-d(i) 양쪽이 같은 주문을 차례로 delete 하면 뒤쪽은 조회만 하고 아무것도 지우지 않으며 예외가 없다")
    void d1_sequentialDeletes_secondIsNoop() {
        SampleOrderId id = seedOrder("R3D-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            consumer.run(() -> orderService.delete(id));
            batch.run(() -> orderService.delete(id));
        }

        assertThat(orderRow(id)).isNull();
        assertThat(sqlOf("consumer", "delete")).hasSize(1);
        assertThat(sqlOf("batch", "select")).hasSize(1);
        assertThat(sqlOf("batch", "delete")).as("뒤쪽은 DELETE 를 보내지 않는다").isEmpty();
    }

    @Test
    @DisplayName("R3-d(ii) 양쪽이 같은 주문을 조회까지 끝낸 뒤 차례로 커밋하면 뒤쪽 커밋의 DELETE 가 0 건 처리로 낙관적 락 예외가 난다")
    void d2_overlappingDeletes_secondCommitFails() {
        SampleOrderId id = seedOrder("R3D-0002", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.run(() -> orderService.delete(id));   // SELECT → remove 예약
            batch.run(() -> orderService.delete(id));      // SELECT(아직 있다) → remove 예약

            consumer.commit();                             // DELETE 1 건
            Throwable thrown = Evidence.capture("batch 커밋 (이미 지워진 행을 DELETE)", batch::commit);
            assertStaleOrderDelete(thrown, id);
        }

        assertThat(orderRow(id)).isNull();
        assertThat(sqlOf("batch", "delete")).singleElement().satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
        // 배치 1000 이면 0 건 DELETE 배치를 버린 직후(Aborting JDBC batch) Hibernate 가 그 키로 SELECT 를 한 번 더 보낸다. 배치를 끄면 없다.
        assertThat(sqlOf("batch", "select")).hasSize(jdbcBatching() ? 2 : 1);
    }

    private void assertStaleOrderUpdate(Throwable thrown, SampleOrderId id) {
        assertRowCountZero(thrown, jdbcBatching(), SampleOrderEntity.class, id.value(), "update lab_ref.sample_order set");
    }

    private void assertStaleOrderDelete(Throwable thrown, SampleOrderId id) {
        assertRowCountZero(thrown, jdbcBatching(), SampleOrderEntity.class, id.value(), "delete from lab_ref.sample_order where order_no=?");
    }
}
