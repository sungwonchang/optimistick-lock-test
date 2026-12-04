package lab.optlock.classic;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.OptimisticLockException;
import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.hibernate.SessionFactory;
import org.hibernate.StaleObjectStateException;
import org.hibernate.StaleStateException;
import org.hibernate.exception.LockAcquisitionException;
import org.hibernate.stat.EntityStatistics;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Isolation;

import java.sql.BatchUpdateException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2 — {@code @Version} 없는 엔티티에서 이미 삭제된 행을 수정할 때의 예외를 배치 크기(0 · 20 · 1000)별로 검증한다.
 */
abstract class AbstractT2DeletedRowUpdateTest {

    @Autowired
    TxActors actors;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    private Long orderId;

    /** JDBC 배치가 켜져 있는지 여부(batch_size &gt; 0). 배치 여부에 따라 메시지와 T2-d 의 cause 체인이 달라진다. */
    protected abstract boolean isJdbcBatchEnabled();

    private String expectedRowCountMessagePrefix() {
        return isJdbcBatchEnabled()
            ? "Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)"
            : "Unexpected row count (expected row count 1 but was 0)";
    }

    private List<Class<?>> expectedRepeatableReadExceptionTypes() {
        return isJdbcBatchEnabled()
            ? List.of(
                CannotAcquireLockException.class,
                LockAcquisitionException.class,
                BatchUpdateException.class,
                PSQLException.class)
            : List.of(
                CannotAcquireLockException.class,
                LockAcquisitionException.class,
                PSQLException.class);
    }

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            orderId = orderRepository.save(new ClassicOrder("init-A", "init-B")).getId();
        });
    }

    @Test
    @DisplayName("T2-a: tx1 이 삭제 · 커밋한 행을 tx2 가 수정 후 커밋하면 처리 건수 0 으로 ObjectOptimisticLockingFailureException 이 발생한다")
    void t2a_updateDeletedRowOnCommit() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete"));
            Throwable thrown = Evidence.capture("tx2 커밋 (삭제된 행 수정)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.startsWith("update lab_classic.classic_order") && sql.endsWith("where id=?"));
        }
    }

    @Test
    @DisplayName("T2-b: tx1 이 삭제 · 커밋한 행을 tx2 가 수정 후 flush 하면 스프링 변환 없이 JPA OptimisticLockException 이 발생한다")
    void t2b_updateDeletedRowOnFlush() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete"));
            Throwable thrown = Evidence.capture("tx2 flush (삭제된 행 수정)", tx2::flush);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                OptimisticLockException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
        }
    }

    @Test
    @DisplayName("T2-c: tx1 이 DELETE 를 flush 해 잠금을 쥔 상태에서 tx2 가 커밋 대기 후 tx1 커밋 시 ObjectOptimisticLockingFailureException 이 발생한다")
    void t2c_overlappingDeleteFlushAndUpdateCommit() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.flush();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete"));
            PendingStep<Void> tx2Commit = tx2.startCommit();
            tx2Commit.awaitBlockedBy(tx1);

            tx1.commit();
            Throwable thrown = tx2Commit.awaitFailure("tx2 커밋 (tx1 DELETE 잠금 대기 후)");

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
        }
    }

    @Test
    @DisplayName("T2-d: tx2 가 REPEATABLE_READ 스냅샷을 잡은 뒤 tx1 이 삭제 · 커밋하면 직렬화 충돌(SQLState 40001)로 CannotAcquireLockException 이 발생한다")
    void t2d_updateDeletedRowUnderRepeatableRead() {
        try (TxActor tx1 = actors.begin("tx1");
             TxActor tx2 = actors.begin("tx2", Isolation.REPEATABLE_READ)) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete-rr"));
            Throwable thrown = Evidence.capture("tx2 커밋 (REPEATABLE_READ 삭제된 행 수정)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactlyElementsOf(expectedRepeatableReadExceptionTypes());
            assertThat(thrown)
                .hasMessageContaining("could not serialize access due to concurrent delete")
                .hasMessageContaining(isJdbcBatchEnabled() ? "could not execute batch" : "could not execute statement");
            assertThat(ExceptionChain.sqlState(thrown)).contains("40001");
        }
    }

    @Test
    @DisplayName("T2-e(flush): 삭제된 행을 수정한 뒤 orderRepository.flush() 를 부르면 리포지토리 프록시가 변환해 ObjectOptimisticLockingFailureException 이 발생한다")
    void t2e_repositoryFlushOnDeletedRow() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete-repo-flush"));
            Throwable thrown = Evidence.capture("tx2 orderRepository.flush (삭제된 행 수정)",
                () -> tx2.run(() -> orderRepository.flush()));

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.startsWith("update lab_classic.classic_order") && sql.endsWith("where id=?"));
        }
    }

    @Test
    @DisplayName("T2-e(saveAndFlush): 삭제된 행을 수정한 뒤 orderRepository.saveAndFlush(entity) 를 부르면 리포지토리 프록시가 변환해 ObjectOptimisticLockingFailureException 이 발생한다")
    void t2e_repositorySaveAndFlushOnDeletedRow() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete-save-and-flush"));
            Throwable thrown = Evidence.capture("tx2 orderRepository.saveAndFlush (삭제된 행 수정)",
                () -> tx2.run(() -> orderRepository.saveAndFlush(inTx2)));

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.startsWith("update lab_classic.classic_order") && sql.endsWith("where id=?"));
        }
    }

    @Test
    @DisplayName("T2-f: @Version 없는 엔티티의 0 건 UPDATE 실패 시 Hibernate optimisticFailureCount 는 비배치에서 1 증가하고 배치(20·1000)에서는 0 이다")
    void t2f_hibernateStatisticsCountsOptimisticFailure() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        EntityStatistics entityStats = statistics.getEntityStatistics(ClassicOrder.class.getName());

        long globalBefore = statistics.getOptimisticFailureCount();
        long entityBefore = entityStats.getOptimisticFailureCount();
        Evidence.note("실패 전 통계: globalOptimisticFailureCount=%d, entityOptimisticFailureCount=%d",
            globalBefore, entityBefore);

        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(orderId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete-stats"));
            Throwable thrown = Evidence.capture("tx2 커밋 (Hibernate 통계 측정)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(expectedRowCountMessagePrefix())
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + orderId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
        }

        long globalAfter = statistics.getOptimisticFailureCount();
        long entityAfter = entityStats.getOptimisticFailureCount();
        long globalDelta = globalAfter - globalBefore;
        long entityDelta = entityAfter - entityBefore;
        Evidence.note("실패 후 통계: globalOptimisticFailureCount=%d (증가량=%d), entityOptimisticFailureCount=%d (증가량=%d)",
            globalAfter, globalDelta, entityAfter, entityDelta);

        // Hibernate 7.4.15: 비배치(ModelMutationHelper.identifiedResultsCheck)만 optimisticFailure 를 집계하고,
        // 배치(BatchImpl.checkRowCounts -> AbstractMutationCoordinator.staleObjectStateException)는 집계하지 않는다.
        long expectedDelta = isJdbcBatchEnabled() ? 0L : 1L;
        assertThat(globalDelta).isEqualTo(expectedDelta);
        assertThat(entityDelta).isEqualTo(expectedDelta);
    }
}
