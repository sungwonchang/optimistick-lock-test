package lab.optlock.classic;

import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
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
 * T3 — 이미 삭제된 행을 다시 삭제할 때 {@code delete(entity)} 와 {@code deleteById(id)} 의 동작 차이를 검증한다.
 */
@LabTest
class T3DeletedRowReDeleteTest {

    @Autowired
    TxActors actors;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    private Long orderId;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            orderId = orderRepository.save(new ClassicOrder("init-A", "init-B")).getId();
        });
    }

    @Test
    @DisplayName("T3-a: tx2 가 읽어 둔 행을 tx1 이 삭제 · 커밋한 뒤 tx2 가 delete(entity) 후 커밋하면 처리 건수 0 으로 ObjectOptimisticLockingFailureException 이 발생한다")
    void t3a_deleteAlreadyDeletedManagedEntity() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> orderRepository.delete(inTx2));
            Throwable thrown = Evidence.capture("tx2 커밋 (이미 삭제된 엔티티 delete)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("delete from lab_classic.classic_order where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("delete from lab_classic.classic_order where id=?"));
        }
    }

    @Test
    @DisplayName("T3-b: tx1 이 삭제 · 커밋한 뒤에 tx2 가 deleteById(id) 를 부르면 조회 결과가 없어 DELETE 없이 정상 종료한다")
    void t3b_deleteByIdAfterAlreadyDeleted() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> orderRepository.deleteById(orderId));
            tx2.commit();
        }

        boolean exists = actors.callInTx(() -> orderRepository.existsById(orderId));
        Evidence.note("최종 DB 행 존재 여부: %s", exists);
        Evidence.note("tx2 SQL 목록: %s", Evidence.sqlOf("tx2"));

        assertThat(exists).isFalse();
        assertThat(Evidence.sqlOf("tx2"))
            .anyMatch(sql -> sql.toLowerCase().startsWith("select"))
            .noneMatch(sql -> sql.toLowerCase().startsWith("delete"));
    }

    @Test
    @DisplayName("T3-c: tx1 이 deleteById 후 flush 해 행 잠금을 쥔 채 tx2 도 deleteById · 커밋하면 잠금 대기 후 0 건 처리로 ObjectOptimisticLockingFailureException 이 발생한다")
    void t3c_overlappingDeleteByIdFlushAndCommit() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.flush();

            tx2.run(() -> orderRepository.deleteById(orderId));
            PendingStep<Void> tx2Commit = tx2.startCommit();
            tx2Commit.awaitBlockedBy(tx1);

            tx1.commit();
            Throwable thrown = tx2Commit.awaitFailure("tx2 커밋 (겹치는 deleteById 잠금 대기 후)");

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("delete from lab_classic.classic_order where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("delete from lab_classic.classic_order where id=?"));
        }
    }
}
