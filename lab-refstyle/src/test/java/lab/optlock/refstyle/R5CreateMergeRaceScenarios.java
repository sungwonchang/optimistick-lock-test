package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.sql.BatchUpdateException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R5 — {@code orderService.create}(= {@code repository.save} = 키가 채워져 있어 merge) 경합.
 *
 * <p>merge 는 먼저 SELECT 하고, 행이 있으면 UPDATE · 없으면 INSERT 한다. 배치 크기별 하위 클래스가 같은 각본을 돌린다.
 */
abstract class R5CreateMergeRaceScenarios extends RefstyleRaceTestSupport {

    /** 이 하위 클래스의 컨텍스트가 JDBC 배치(1000)를 쓰면 true, 배치를 끄면 false. */
    protected abstract boolean jdbcBatching();

    @Test
    @DisplayName("R5-a 이미 있는 키로 create 하면 예외 없이 SELECT 후 UPDATE 로 기존 행을 덮어쓴다(수정 대상이 아닌 회원 번호 · 주문 일시까지)")
    void a_createWithExistingKey_overwritesViaMerge() {
        SampleOrderId id = seedOrder("R5A-0001", SampleOrderStatus.PAID);
        Instant otherOrderedAt = Instant.parse("2026-12-03T00:00:00Z");

        try (TxActor consumer = actors.actor("consumer")) {
            consumer.call(() -> orderService.create(SampleOrder.builder()
                .id(id)
                .status(SampleOrderStatus.ORDERED)
                .orderedAt(otherOrderedAt)
                .memberNo("M-9999")
                .receiverName("consumer-receiver")
                .totalPayAmount(new BigDecimal("9900"))
                .build()));
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.receiverName()).isEqualTo("consumer-receiver");
        assertThat(row.status()).isEqualTo("ORDERED");
        assertThat(row.memberNo()).as("update 로는 바뀌지 않는 컬럼도 merge 는 덮어쓴다").isEqualTo("M-9999");
        assertThat(row.deliveryMemo()).as("모델에 없던 값은 null 로 덮인다").isNull();
        assertThat(row.createdBy()).as("created_by 는 updatable=false 라 그대로").isEqualTo(SEED_THREAD);
        assertThat(row.updatedBy()).isEqualTo("consumer");

        List<String> consumerSql = Evidence.sqlOf("consumer");
        assertThat(consumerSql).hasSize(2);
        assertThat(consumerSql.get(0)).startsWith("select ").endsWith("where soe1_0.order_no=?");
        assertThat(consumerSql.get(1)).startsWith("update lab_ref.sample_order set ").endsWith("where order_no=?");
        assertThat(sqlOf("consumer", "insert")).isEmpty();
    }

    @Test
    @DisplayName("R5-b 같은 새 키로 양쪽이 겹쳐 create 하면 batch 의 INSERT 는 consumer 의 커밋을 기다렸다가 유니크 위반(23505)으로 실패한다 — flush 시점(EntityManager 직접)")
    void b1_concurrentCreateSameNewKey_uniqueViolationAtFlush() {
        SampleOrderId id = new SampleOrderId("R5B-0001");

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.call(() -> orderService.create(orderModel(id, SampleOrderStatus.ORDERED, "consumer-receiver")));
            batch.call(() -> orderService.create(orderModel(id, SampleOrderStatus.ORDERED, "batch-receiver")));

            consumer.flush();                                   // consumer 의 INSERT 가 나간다(커밋 전)
            PendingStep<Void> batchFlush = batch.startFlush();  // batch 의 INSERT 는 같은 키의 커밋 여부를 기다린다
            batchFlush.awaitBlockedBy(consumer);

            consumer.commit();
            Throwable thrown = batchFlush.awaitFailure("batch flush (같은 키 INSERT)");
            Evidence.note("TxActor.flush 는 EntityManager.flush 를 직접 부르므로 스프링의 예외 변환을 거치지 않는다(앱에서 보는 모양은 b2)");

            assertThat(ExceptionChain.typesOf(thrown)).containsExactlyElementsOf(uniqueViolationCause());
            assertUniqueViolationMessage(thrown);
        }

        assertThat(orderRow(id).receiverName()).isEqualTo("consumer-receiver");
    }

    @Test
    @DisplayName("R5-b 같은 새 키로 양쪽이 겹쳐 create 하면 batch 의 커밋은 consumer 의 커밋을 기다렸다가 유니크 위반(23505)으로 실패한다 — 커밋 시점(스프링 예외 변환)")
    void b2_concurrentCreateSameNewKey_uniqueViolationAtCommit() {
        SampleOrderId id = new SampleOrderId("R5B-0002");

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.call(() -> orderService.create(orderModel(id, SampleOrderStatus.ORDERED, "consumer-receiver")));
            batch.call(() -> orderService.create(orderModel(id, SampleOrderStatus.ORDERED, "batch-receiver")));

            consumer.flush();
            PendingStep<Void> batchCommit = batch.startCommit();
            batchCommit.awaitBlockedBy(consumer);

            consumer.commit();
            Throwable thrown = batchCommit.awaitFailure("batch 커밋 (같은 키 INSERT)");

            // 스프링은 DuplicateKeyException 이 아니라 DataIntegrityViolationException 그 자체로 바꾼다.
            List<Class<?>> expected = new ArrayList<>();
            expected.add(DataIntegrityViolationException.class);
            expected.addAll(uniqueViolationCause());
            assertThat(ExceptionChain.typesOf(thrown)).containsExactlyElementsOf(expected);
            assertUniqueViolationMessage(thrown);
        }

        assertThat(orderRow(id).receiverName()).isEqualTo("consumer-receiver");
    }

    @Test
    @DisplayName("R5-c batch 가 있는 키로 create(merge 가 SELECT 후 UPDATE 예약)한 사이 consumer 가 그 주문을 지우고 커밋하면 batch 커밋의 UPDATE 가 0 건 처리로 낙관적 락 예외가 난다")
    void c_mergeUpdateRacesWithDelete_updateCountZero() {
        SampleOrderId id = seedOrder("R5C-0001", SampleOrderStatus.PAID);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            batch.call(() -> orderService.create(orderModel(id, SampleOrderStatus.PREPARING, "batch-receiver")));

            consumer.run(() -> orderService.delete(id));

            Throwable thrown = Evidence.capture("batch 커밋 (merge 가 예약한 UPDATE, 행은 이미 지워짐)", batch::commit);
            assertRowCountZero(thrown, jdbcBatching(), SampleOrderEntity.class, id.value(), "update lab_ref.sample_order set");
        }

        assertThat(orderRow(id)).isNull();
        assertThat(sqlOf("batch", "insert")).as("merge 는 SELECT 로 행을 찾았으므로 INSERT 가 아니라 UPDATE 를 예약했다").isEmpty();
    }

    /** 유니크 위반의 Hibernate 쪽 체인. 배치로 보내면 pgjdbc 가 BatchUpdateException 으로 한 번 더 감싼다. */
    private List<Class<?>> uniqueViolationCause() {
        return jdbcBatching()
            ? List.of(ConstraintViolationException.class, BatchUpdateException.class, PSQL_EXCEPTION)
            : List.of(ConstraintViolationException.class, PSQL_EXCEPTION);
    }

    private static void assertUniqueViolationMessage(Throwable thrown) {
        assertThat(ExceptionChain.sqlState(thrown)).contains("23505");
        assertThat(thrown).hasMessageContaining("duplicate key value violates unique constraint \"sample_order_pkey\"");
    }
}
