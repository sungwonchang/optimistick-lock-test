package lab.optlock.classic;

import lab.optlock.classic.entity.AllLockOrder;
import lab.optlock.classic.entity.DirtyLockOrder;
import lab.optlock.classic.repository.AllLockOrderRepository;
import lab.optlock.classic.repository.DirtyLockOrderRepository;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T7 — {@code @Version} 없는 낙관적 락({@code @OptimisticLocking(type = DIRTY / ALL)}) 대조군 검증.
 */
@LabTest
class T7VersionlessOptimisticLockingTest {

    @Autowired
    TxActors actors;

    @Autowired
    DirtyLockOrderRepository dirtyLockOrderRepository;

    @Autowired
    AllLockOrderRepository allLockOrderRepository;

    private Long dirtyOrderId;
    private Long allOrderId;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            dirtyLockOrderRepository.deleteAllInBatch();
            allLockOrderRepository.deleteAllInBatch();

            dirtyOrderId = dirtyLockOrderRepository.save(new DirtyLockOrder("init-A", "init-B")).getId();
            allOrderId = allLockOrderRepository.save(new AllLockOrder("init-A", "init-B")).getId();
        });
    }

    @Test
    @DisplayName("T7-a: @DynamicUpdate + @OptimisticLocking(DIRTY) 에서 같은 필드를 양쪽이 수정하면 WHERE 에 변경 전 값이 들어가 뒤쪽이 예외로 실패한다")
    void t7a_dirtyLockSameFieldConflict() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            DirtyLockOrder inTx1 = tx1.call(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());
            DirtyLockOrder inTx2 = tx2.call(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-A"));
            Throwable thrown = Evidence.capture("tx2 커밋 (DIRTY 같은 필드 충돌)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            // @DynamicUpdate 는 batch_size=1000 이어도 비배치 경로(MutationExecutorSingleNonBatched)를 탄다.
            assertThat(thrown)
                .hasMessageContaining("Unexpected row count (expected row count 1 but was 0)")
                .hasMessageContaining("update lab_classic.classic_order_dirty_lock set field_a=? where id=? and field_a=?")
                .hasMessageContaining("lab.optlock.classic.entity.DirtyLockOrder with id '" + dirtyOrderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("update lab_classic.classic_order_dirty_lock set field_a=? where id=? and field_a=?"));
        }

        DirtyLockOrder result = actors.callInTx(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());
        assertThat(result.getFieldA()).isEqualTo("tx1-A");
        assertThat(result.getFieldB()).isEqualTo("init-B");
    }

    @Test
    @DisplayName("T7-b: @DynamicUpdate + @OptimisticLocking(DIRTY) 에서 서로 다른 필드를 수정하면 각자 바꾼 컬럼만 WHERE 에 들어가 예외 없이 둘 다 반영된다")
    void t7b_dirtyLockDifferentFieldsNoConflict() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            DirtyLockOrder inTx1 = tx1.call(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());
            DirtyLockOrder inTx2 = tx2.call(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            tx2.commit();
        }

        DirtyLockOrder result = actors.callInTx(() -> dirtyLockOrderRepository.findById(dirtyOrderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        List<String> tx2Updates = Evidence.sqlOf("tx2").stream()
            .filter(sql -> sql.toLowerCase().startsWith("update"))
            .toList();
        Evidence.note("tx2 UPDATE SQL: %s", tx2Updates);

        assertThat(result.getFieldA()).isEqualTo("tx1-A");
        assertThat(result.getFieldB()).isEqualTo("tx2-B");
        assertThat(tx2Updates).hasSize(1);
        assertThat(tx2Updates.getFirst())
            .isEqualTo("update lab_classic.classic_order_dirty_lock set field_b=? where id=? and field_b=?");
    }

    @Test
    @DisplayName("T7-c: @DynamicUpdate + @OptimisticLocking(ALL) 에서 서로 다른 필드를 수정해도 WHERE 에 전체 컬럼이 들어가 뒤쪽이 예외로 실패한다")
    void t7c_allLockDifferentFieldsConflict() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            AllLockOrder inTx1 = tx1.call(() -> allLockOrderRepository.findById(allOrderId).orElseThrow());
            AllLockOrder inTx2 = tx2.call(() -> allLockOrderRepository.findById(allOrderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            Throwable thrown = Evidence.capture("tx2 커밋 (ALL 서로 다른 필드 충돌)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Unexpected row count (expected row count 1 but was 0)")
                .hasMessageContaining("update lab_classic.classic_order_all_lock set field_b=? where id=? and field_a=? and field_b=?")
                .hasMessageContaining("lab.optlock.classic.entity.AllLockOrder with id '" + allOrderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("update lab_classic.classic_order_all_lock set field_b=? where id=? and field_a=? and field_b=?"));
        }

        AllLockOrder result = actors.callInTx(() -> allLockOrderRepository.findById(allOrderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());
        assertThat(result.getFieldA()).isEqualTo("tx1-A");
        assertThat(result.getFieldB()).isEqualTo("init-B");
    }
}
