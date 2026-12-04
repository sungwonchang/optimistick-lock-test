package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntity;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntityId;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectRetrievalFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R4 — 자식 행(주문 상품) 경합. 컨슈머와 배치가 부딪히는 상황에 가장 가깝다.
 *
 * <p>주문 상품은 복합키 {@code (order_no, line_no)} 이고 부모와 JPA 연관관계가 없다. 일괄 삭제({@code deleteAllByOrderNo})는
 * 파생 삭제 쿼리라 SELECT 한 뒤 행마다 DELETE 를 보낸다. 배치 크기별 하위 클래스가 같은 각본을 돌린다.
 */
abstract class R4OrderLineRaceScenarios extends RefstyleRaceTestSupport {

    /** 이 하위 클래스의 컨텍스트가 JDBC 배치(1000)를 쓰면 true, 배치를 끄면 false. */
    protected abstract boolean jdbcBatching();

    @Test
    @DisplayName("R4-a batch 가 상품을 조회 · 수정만 해 둔 사이 consumer 가 그 주문의 상품을 일괄 삭제 · 커밋하면 batch 커밋의 UPDATE 가 0 건 처리로 낙관적 락 예외가 난다")
    void a_pendingLineUpdate_thenLinesDeleted_updateCountZero() {
        String orderNo = seedOrderWithLines("R4A-0001");

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            SampleOrderLine line = batch.call(() -> lineService.get(orderNo, 1L));
            batch.call(() -> lineService.update(line.toBuilder().quantity(5).build()));

            consumer.run(() -> lineService.deleteAllByOrderNo(orderNo));
            Evidence.note("consumer 일괄 삭제 커밋 뒤 남은 상품 순번: %s", lineNosOf(orderNo));

            Throwable thrown = Evidence.capture("batch 커밋 (지워진 상품을 UPDATE)", batch::commit);
            assertStaleLine(thrown, orderNo, 1L, "update lab_ref.sample_order_line set");
        }

        assertThat(lineNosOf(orderNo)).isEmpty();
        assertThat(sqlOf("batch", "update")).singleElement()
            .satisfies(sql -> assertThat(sql).endsWith("where line_no=? and order_no=?"));
    }

    @Test
    @DisplayName("R4-b 양쪽이 같은 주문의 상품 일괄 삭제를 SELECT 까지 겹쳐 부르고 consumer 가 먼저 커밋하면 batch 커밋의 첫 DELETE 가 0 건 처리로 낙관적 락 예외가 난다")
    void b_overlappingDeleteAll_secondCommitFails() {
        String orderNo = seedOrderWithLines("R4B-0001");

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.run(() -> lineService.deleteAllByOrderNo(orderNo));   // SELECT → 행마다 remove 예약
            batch.run(() -> lineService.deleteAllByOrderNo(orderNo));      // SELECT(아직 있다) → remove 예약

            consumer.commit();                                             // DELETE 2 건
            Throwable thrown = Evidence.capture("batch 커밋 (이미 지워진 상품을 DELETE)", batch::commit);
            assertStaleLine(thrown, orderNo, 1L, "delete from lab_ref.sample_order_line where line_no=? and order_no=?");
        }

        assertThat(lineNosOf(orderNo)).isEmpty();
        // 배치 1000 이면 DELETE 2 건이 한 배치로 나가고 첫 건에서 검사가 실패한다. 배치를 끄면 첫 DELETE 를 보낸 직후 실패해 둘째는 나가지 않는다.
        assertThat(sqlOf("batch", "delete")).hasSize(jdbcBatching() ? 2 : 1);
        // 배치 1000 이면 0 건 DELETE 배치를 버린 직후(Aborting JDBC batch) Hibernate 가 첫 상품 키로 SELECT 를 한 번 더 보낸다. 배치를 끄면 없다.
        assertThat(sqlOf("batch", "select")).hasSize(jdbcBatching() ? 2 : 1);
    }

    @Test
    @DisplayName("R4-c(1) consumer 의 도메인 삭제(상품 → 주문) DELETE 가 커밋 전이면 batch 의 상품 update 는 그 잠금을 기다리고, consumer 커밋 뒤 0 건 처리로 낙관적 락 예외가 난다")
    void c1_lineUpdateWaitsOnDomainDelete_thenUpdateCountZero() {
        String orderNo = seedOrderWithLines("R4C-0001");
        SampleOrderId orderId = new SampleOrderId(orderNo);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            SampleOrderLine line = batch.call(() -> lineService.get(orderNo, 1L));

            consumer.run(() -> domainService.delete(orderId));
            consumer.flush();   // 상품 · 주문 DELETE 가 나가고 행 잠금을 쥔다

            // batch: 서비스 트랜잭션으로 상품 update. 조회는 커밋 전 삭제를 못 보므로 성공하고, 커밋의 UPDATE 가 기다린다.
            PendingStep<SampleOrderLine> batchUpdate = batch.start(() -> lineService.update(line.toBuilder().quantity(7).build()));
            batchUpdate.awaitBlockedBy(consumer);

            consumer.commit();
            Throwable thrown = batchUpdate.awaitFailure("batch lineService.update (기다린 뒤 지워진 상품을 UPDATE)");
            assertStaleLine(thrown, orderNo, 1L, "update lab_ref.sample_order_line set");
        }

        assertThat(orderRow(orderId)).isNull();
        assertThat(lineNosOf(orderNo)).isEmpty();
    }

    @Test
    @DisplayName("R4-c(2) consumer 의 도메인 삭제 DELETE 가 커밋 전이면 batch 의 changeReceiver 는 잠가 읽기(NOWAIT)에서 바로 실패하고, consumer 커밋 뒤 다시 부르면 조회 실패(ObjectRetrievalFailureException)다")
    void c2_changeReceiverFailsFastOnDomainDelete() {
        String orderNo = seedOrderWithLines("R4C-0002");
        SampleOrderId orderId = new SampleOrderId(orderNo);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            consumer.run(() -> domainService.delete(orderId));
            consumer.flush();

            Throwable locked = Evidence.capture("batch changeReceiver (consumer 의 DELETE 가 커밋 전)",
                () -> batch.call(() -> domainService.changeReceiver(orderId, "batch-receiver")));
            assertThat(consumer.isActive()).as("consumer 가 커밋하기 전에 batch 가 끝났다(기다리지 않았다)").isTrue();
            assertNowaitLockFailure(locked);

            consumer.commit();
            Throwable gone = Evidence.capture("batch changeReceiver 재호출 (consumer 커밋 뒤)",
                () -> batch.call(() -> domainService.changeReceiver(orderId, "batch-receiver")));
            assertThat(ExceptionChain.typesOf(gone)).containsExactly(ObjectRetrievalFailureException.class);
            assertThat(gone).hasMessageContaining("with identifier [" + orderNo + "]: not found");
        }

        assertThat(orderRow(orderId)).isNull();
    }

    @Test
    @DisplayName("R4-c(3) batch 가 changeReceiver 로 주문을 잠근 동안 consumer 가 도메인 삭제를 부르면 주문 DELETE 가 batch 의 커밋을 기다렸다가 예외 없이 지운다")
    void c3_domainDeleteWaitsOnChangeReceiverLock_thenDeletes() {
        String orderNo = seedOrderWithLines("R4C-0003");
        SampleOrderId orderId = new SampleOrderId(orderNo);

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.actor("consumer")) {
            batch.call(() -> domainService.changeReceiver(orderId, "batch-receiver"));   // FOR NO KEY UPDATE 잠금

            // consumer: 서비스 트랜잭션으로 도메인 삭제. 조회(잠금 없음)는 지나가고 커밋의 주문 DELETE 가 batch 의 잠금을 기다린다.
            PendingStep<Void> consumerDelete = consumer.startRun(() -> domainService.delete(orderId));
            consumerDelete.awaitBlockedBy(batch);

            batch.commit();
            consumerDelete.await();   // 예외 없이 끝난다
        }

        Evidence.note("최종: 주문 행=%s, 상품 순번=%s", orderRow(orderId), lineNosOf(orderNo));
        assertThat(orderRow(orderId)).isNull();
        assertThat(lineNosOf(orderNo)).isEmpty();
        assertThat(sqlOf("batch", "update")).singleElement().satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
    }

    @Test
    @DisplayName("R4-d(1) consumer 가 한 트랜잭션에서 상품을 지우고 다른 순번으로 새로 넣은 뒤 커밋하면, 그 전에 옛 상품을 읽어 둔 batch 의 update 커밋이 0 건 처리로 낙관적 락 예외가 난다")
    void d1_replaceLinesWithNewLineNos_staleUpdateFails() {
        String orderNo = seedOrderWithLines("R4D-0001");

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.begin("consumer")) {
            SampleOrderLine old = batch.call(() -> lineService.get(orderNo, 1L));
            batch.call(() -> lineService.update(old.toBuilder().quantity(9).build()));

            consumer.run(() -> {
                lineService.deleteAllByOrderNo(orderNo);
                lineService.createAll(List.of(lineModel(orderNo, 3L), lineModel(orderNo, 4L)));
            });
            consumer.commit();
            Evidence.note("consumer 통째 교체 커밋 뒤 상품 순번: %s", lineNosOf(orderNo));

            Throwable thrown = Evidence.capture("batch 커밋 (교체돼 사라진 순번 1 을 UPDATE)", batch::commit);
            assertStaleLine(thrown, orderNo, 1L, "update lab_ref.sample_order_line set");
        }

        assertThat(lineNosOf(orderNo)).containsExactly(3L, 4L);
    }

    @Test
    @DisplayName("R4-d(2) consumer 가 상품을 지우고 같은 순번으로 다시 넣으면 batch 의 옛 상품 update 는 예외 없이 새 행을 덮어쓰고, 수정하지 않은 단품 컬럼까지 옛 값으로 되돌린다")
    void d2_replaceLinesWithSameLineNos_staleUpdateOverwrites() {
        String orderNo = seedOrderWithLines("R4D-0002");

        try (TxActor batch = actors.begin("batch"); TxActor consumer = actors.begin("consumer")) {
            SampleOrderLine old = batch.call(() -> lineService.get(orderNo, 1L));
            batch.call(() -> lineService.update(old.toBuilder().quantity(9).build()));

            // consumer: 같은 순번(1, 2)으로 단품이 다른 새 상품을 넣는다.
            consumer.run(() -> {
                lineService.deleteAllByOrderNo(orderNo);
                lineService.createAll(List.of(
                    lineModel(orderNo, 1L).toBuilder().itemNo("NEW-ITEM-1").itemName("new item 1").quantity(20).build(),
                    lineModel(orderNo, 2L).toBuilder().itemNo("NEW-ITEM-2").itemName("new item 2").quantity(20).build()));
            });
            consumer.commit();
            Evidence.note("consumer 통째 교체 커밋 뒤 상품 1: %s", lineRow(orderNo, 1L));

            batch.commit();   // 예외 없이 끝난다
        }

        LineRow line1 = lineRow(orderNo, 1L);
        LineRow line2 = lineRow(orderNo, 2L);
        Evidence.note("최종 상품 1: %s", line1);
        Evidence.note("최종 상품 2: %s", line2);

        assertThat(line1.quantity()).isEqualTo(9);
        assertThat(line1.itemNo()).as("batch 가 든 옛 엔티티의 단품 번호가 UPDATE 에 실려 새 값을 되돌렸다").isEqualTo("ITEM-1");
        assertThat(line1.itemName()).isEqualTo("item 1");
        assertThat(line1.createdBy()).isEqualTo("consumer");
        assertThat(line1.updatedBy()).isEqualTo("batch");
        assertThat(line2.itemNo()).isEqualTo("NEW-ITEM-2");
        assertThat(sqlOf("batch", "update")).singleElement()
            .satisfies(sql -> assertThat(sql).contains("item_no=?", "item_name=?").endsWith("where line_no=? and order_no=?"));
    }

    /** 주문(결제 완료) 한 건과 상품 1, 2 를 넣는다. */
    private String seedOrderWithLines(String orderNo) {
        seedOrder(orderNo, SampleOrderStatus.PAID);
        seedLines(orderNo, 1L, 2L);
        return orderNo;
    }

    private void assertStaleLine(Throwable thrown, String orderNo, long lineNo, String sqlPrefix) {
        assertRowCountZero(thrown, jdbcBatching(), SampleOrderLineEntity.class, new SampleOrderLineEntityId(orderNo, lineNo), sqlPrefix);
    }
}
