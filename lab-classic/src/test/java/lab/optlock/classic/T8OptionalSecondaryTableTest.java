package lab.optlock.classic;

import jakarta.persistence.EntityManager;
import lab.optlock.classic.entity.SecondaryTableOrder;
import lab.optlock.classic.repository.SecondaryTableOrderRepository;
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
 * T8 — 선택적 보조 테이블({@code @SecondaryTable})에서 0 건 UPDATE 가 예외가 되지 않는 조건과 주 테이블 삭제 대조군 검증.
 */
@LabTest
class T8OptionalSecondaryTableTest {

    @Autowired
    TxActors actors;

    @Autowired
    EntityManager entityManager;

    @Autowired
    SecondaryTableOrderRepository secondaryTableOrderRepository;

    @BeforeEach
    void clean() {
        actors.inTx(() -> {
            entityManager.createNativeQuery("delete from lab_classic.classic_order_detail").executeUpdate();
            entityManager.createNativeQuery("delete from lab_classic.classic_order_primary").executeUpdate();
        });
    }

    @Test
    @DisplayName("T8-a: 보조 테이블 컬럼이 null 이라 보조 행이 없는 상태에서 보조 컬럼에 값을 넣고 커밋하면 예외 없이 INSERT 된다")
    void t8a_insertSecondaryRowWhenInitiallyAbsent() {
        Long id = actors.callInTx(() ->
            secondaryTableOrderRepository.save(new SecondaryTableOrder("init-A", null)).getId());

        long detailCountBefore = countDetailRows(id);
        Evidence.note("초기 보조 테이블 행 수(order_id=%d): %d", id, detailCountBefore);
        assertThat(detailCountBefore).isZero();

        try (TxActor tx1 = actors.begin("tx1")) {
            SecondaryTableOrder inTx1 = tx1.call(() -> secondaryTableOrderRepository.findById(id).orElseThrow());
            tx1.run(() -> inTx1.setDetailNote("added-detail"));
            tx1.commit();
        }

        SecondaryTableOrder reloaded = actors.callInTx(() -> secondaryTableOrderRepository.findById(id).orElseThrow());
        long detailCountAfter = countDetailRows(id);
        Evidence.note("최종 DB 값: fieldA=%s, detailNote=%s, 보조 행 수=%d",
            reloaded.getFieldA(), reloaded.getDetailNote(), detailCountAfter);

        assertThat(reloaded.getFieldA()).isEqualTo("init-A");
        assertThat(reloaded.getDetailNote()).isEqualTo("added-detail");
        assertThat(detailCountAfter).isEqualTo(1L);
        assertThat(Evidence.sqlOf("tx1"))
            .anyMatch(sql -> sql.startsWith("insert into lab_classic.classic_order_detail")
                && sql.contains("on conflict (order_id) do nothing"));
    }

    @Test
    @DisplayName("T8-b: tx1 이 보조 행만 네이티브 DELETE 로 지운 뒤 tx2 가 보조 컬럼을 수정 · 커밋하면 0 건 UPDATE 가 예외가 되지 않고 INSERT 로 복구된다")
    void t8b_secondaryRowDeletedConcurrentlyByOtherTx() {
        Long id = actors.callInTx(() ->
            secondaryTableOrderRepository.save(new SecondaryTableOrder("init-A", "init-detail")).getId());

        assertThat(countDetailRows(id)).isEqualTo(1L);

        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            SecondaryTableOrder inTx2 = tx2.call(() -> secondaryTableOrderRepository.findById(id).orElseThrow());

            int deleted = tx1.call(() -> entityManager
                .createNativeQuery("delete from lab_classic.classic_order_detail where order_id = :id")
                .setParameter("id", id)
                .executeUpdate());
            tx1.commit();
            Evidence.note("tx1 네이티브 보조 행 삭제 건수: %d", deleted);
            assertThat(deleted).isEqualTo(1);

            tx2.run(() -> inTx2.setDetailNote("tx2-detail"));
            tx2.commit();
        }

        SecondaryTableOrder reloaded = actors.callInTx(() -> secondaryTableOrderRepository.findById(id).orElseThrow());
        long detailCountAfter = countDetailRows(id);
        Evidence.note("최종 DB 값: fieldA=%s, detailNote=%s, 보조 행 수=%d",
            reloaded.getFieldA(), reloaded.getDetailNote(), detailCountAfter);
        Evidence.note("tx2 SQL: %s", Evidence.sqlOf("tx2"));

        assertThat(reloaded.getFieldA()).isEqualTo("init-A");
        assertThat(reloaded.getDetailNote()).isEqualTo("tx2-detail");
        assertThat(detailCountAfter).isEqualTo(1L);
        // 선택적 보조 테이블 UPDATE 가 0 건을 반환하자 예외 대신 INSERT(on conflict do nothing)로 이어진다.
        assertThat(Evidence.sqlOf("tx2"))
            .anyMatch(sql -> sql.equals("update lab_classic.classic_order_detail set detail_note=? where order_id=?"))
            .anyMatch(sql -> sql.startsWith("insert into lab_classic.classic_order_detail")
                && sql.contains("on conflict (order_id) do nothing"));
    }

    @Test
    @DisplayName("T8-c: 대조 — 같은 @SecondaryTable 엔티티의 주 테이블 행이 삭제된 뒤 tx2 가 주 테이블 컬럼을 수정 · 커밋하면 ObjectOptimisticLockingFailureException 이 발생한다")
    void t8c_controlPrimaryRowDeletedConcurrently() {
        Long id = actors.callInTx(() ->
            secondaryTableOrderRepository.save(new SecondaryTableOrder("init-A", "init-detail")).getId());

        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            SecondaryTableOrder inTx2 = tx2.call(() -> secondaryTableOrderRepository.findById(id).orElseThrow());

            tx1.run(() -> secondaryTableOrderRepository.deleteById(id));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-primary"));
            Throwable thrown = Evidence.capture("tx2 커밋 (주 테이블 행 삭제 후 수정)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)")
                .hasMessageContaining("update lab_classic.classic_order_primary set field_a=? where id=?")
                .hasMessageContaining("lab.optlock.classic.entity.SecondaryTableOrder with id '" + id + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals("update lab_classic.classic_order_primary set field_a=? where id=?"));
        }
    }

    private long countDetailRows(Long orderId) {
        return actors.callInTx(() -> ((Number) entityManager
            .createNativeQuery("select count(*) from lab_classic.classic_order_detail where order_id = :id")
            .setParameter("id", orderId)
            .getSingleResult()).longValue());
    }
}
