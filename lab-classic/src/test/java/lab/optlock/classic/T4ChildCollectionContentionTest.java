package lab.optlock.classic;

import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.entity.ClassicOrderLine;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.hibernate.StaleObjectStateException;
import org.hibernate.StaleStateException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T4 — {@code @OneToMany(cascade = ALL, orphanRemoval = true)} 자식 컬렉션 경합 검증.
 */
@LabTest
class T4ChildCollectionContentionTest {

    @Autowired
    TxActors actors;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    private Long orderId;
    private Long line1Id;
    private Long line2Id;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();

            ClassicOrder order = new ClassicOrder("init-A", "init-B");
            ClassicOrderLine line1 = order.addLine("line-1");
            ClassicOrderLine line2 = order.addLine("line-2");
            orderRepository.saveAndFlush(order);

            orderId = order.getId();
            line1Id = line1.getId();
            line2Id = line2.getId();
        });
    }

    @Test
    @DisplayName("T4-a: tx1 이 자식을 orphanRemoval 로 삭제 · 커밋한 뒤 tx2 가 같은 자식을 수정 후 커밋하면 처리 건수 0 으로 예외가 발생한다")
    void t4a_orphanRemovedChildUpdatedByOtherTx() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findWithLinesById(orderId).orElseThrow());

            tx1.run(() -> {
                ClassicOrder inTx1 = orderRepository.findWithLinesById(orderId).orElseThrow();
                inTx1.removeLine(findLine(inTx1, line1Id));
            });
            tx1.commit();

            tx2.run(() -> findLine(inTx2, line1Id).setLineValue("tx2-updated"));
            Throwable thrown = Evidence.capture("tx2 커밋 (삭제된 자식 수정)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("update lab_classic.classic_order_line set line_value=?,order_id=? where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrderLine with id '" + line1Id + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("update lab_classic.classic_order_line set line_value=?,order_id=? where id=?"));
        }
    }

    @Test
    @DisplayName("T4-b: tx1 이 자식 하나를 orphanRemoval 로 삭제 · 커밋한 뒤 tx2 가 컬렉션을 통째로 교체하고 커밋하면 삭제 0 건으로 예외가 발생한다")
    void t4b_orphanRemovedChildThenCollectionReplaced() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findWithLinesById(orderId).orElseThrow());

            tx1.run(() -> {
                ClassicOrder inTx1 = orderRepository.findWithLinesById(orderId).orElseThrow();
                inTx1.removeLine(findLine(inTx1, line1Id));
            });
            tx1.commit();

            tx2.run(() -> {
                inTx2.getLines().clear();
                inTx2.addLine("tx2-new-line");
            });
            Throwable thrown = Evidence.capture("tx2 커밋 (자식 삭제 후 컬렉션 통째 교체)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("delete from lab_classic.classic_order_line where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrderLine with id '" + line1Id + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.startsWith("insert into lab_classic.classic_order_line"))
                .anyMatch(sql -> sql.equals("delete from lab_classic.classic_order_line where id=?"));
        }

        // tx2 가 롤백되어 tx1 이 남긴 line2 만 남아 있는지 확인
        long remaining = actors.callInTx(() -> orderLineRepository.count());
        Evidence.note("tx2 롤백 후 남은 classic_order_line 건수: %d (line2Id=%d)", remaining, line2Id);
        assertThat(remaining).isEqualTo(1L);
    }

    @Test
    @DisplayName("T4-c: tx1 과 tx2 가 같은 자식을 각각 orphanRemoval 로 제거하면 뒤쪽 커밋에서 삭제 0 건으로 예외가 발생한다")
    void t4c_bothTxsRemoveSameChild() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findWithLinesById(orderId).orElseThrow());

            tx1.run(() -> {
                ClassicOrder inTx1 = orderRepository.findWithLinesById(orderId).orElseThrow();
                inTx1.removeLine(findLine(inTx1, line1Id));
            });
            tx1.commit();

            tx2.run(() -> inTx2.removeLine(findLine(inTx2, line1Id)));
            Throwable thrown = Evidence.capture("tx2 커밋 (같은 자식 중복 제거)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("delete from lab_classic.classic_order_line where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrderLine with id '" + line1Id + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("delete from lab_classic.classic_order_line where id=?"));
        }
    }

    private static ClassicOrderLine findLine(ClassicOrder order, Long lineId) {
        return order.getLines().stream()
            .filter(line -> line.getId().equals(lineId))
            .findFirst()
            .orElseThrow();
    }
}
