package lab.optlock.classic;

import lab.optlock.classic.entity.AssignedIdOrder;
import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.repository.AssignedIdOrderRepository;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.hibernate.StaleObjectStateException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T5 — {@code repository.save()} 에 detached 엔티티를 넘기는 merge 경로 검증(Hibernate 7.4).
 *
 * <p>이 저장소에는 Hibernate 7.4 하나만 있으므로 6.4 와의 버전 차이는 테스트하지 않는다.
 */
@LabTest
class T5MergeDetachedEntityTest {

    private static final long ASSIGNED_ID = 100L;
    private static final long NEVER_EXISTED_ID = 999_999L;

    @Autowired
    TxActors actors;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    @Autowired
    AssignedIdOrderRepository assignedIdOrderRepository;

    private Long savedGeneratedId;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            assignedIdOrderRepository.deleteAllInBatch();

            savedGeneratedId = orderRepository.save(new ClassicOrder("init-A", "init-B")).getId();
            assignedIdOrderRepository.save(new AssignedIdOrder(ASSIGNED_ID, "init-A", "init-B"));
        });
    }

    @Test
    @DisplayName("T5-a: 생성형 @Id 행을 삭제 · 커밋한 뒤 id 가 채워진 detached 인스턴스를 save() 하면 @Version 없이도 merge 단계에서 예외가 발생한다")
    void t5a_saveDetachedGeneratedIdAfterRowDeleted() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> orderRepository.deleteById(savedGeneratedId));
            tx1.commit();

            ClassicOrder detached = ClassicOrder.detached(savedGeneratedId, "detached-A", "detached-B");
            Throwable thrown = Evidence.capture("tx2 save(삭제된 생성형 @Id detached)",
                () -> tx2.run(() -> orderRepository.save(detached)));

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Row was already updated or deleted by another transaction")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + savedGeneratedId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.toLowerCase().startsWith("select"))
                .noneMatch(sql -> sql.toLowerCase().startsWith("update"))
                .noneMatch(sql -> sql.toLowerCase().startsWith("insert"));
        }
    }

    @Test
    @DisplayName("T5-b: 한 번도 존재하지 않은 id 를 채운 생성형 @Id 인스턴스를 save() 해도 동일하게 merge 단계에서 ObjectOptimisticLockingFailureException 이 발생한다")
    void t5b_saveGeneratedIdWithNeverExistedId() {
        try (TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder ghost = ClassicOrder.detached(NEVER_EXISTED_ID, "ghost-A", "ghost-B");
            Throwable thrown = Evidence.capture("tx2 save(존재한 적 없는 생성형 @Id)",
                () -> tx2.run(() -> orderRepository.save(ghost)));

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class);
            assertThat(thrown)
                .hasMessageContaining("Row was already updated or deleted by another transaction")
                .hasMessageContaining("lab.optlock.classic.entity.ClassicOrder with id '" + NEVER_EXISTED_ID + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.toLowerCase().startsWith("select"))
                .noneMatch(sql -> sql.toLowerCase().startsWith("insert"));
        }
    }

    @Test
    @DisplayName("T5-c: 대조군 — 키를 직접 넣는(생성형 아님) 엔티티는 삭제된 뒤 detached 인스턴스를 save() 하면 SELECT 후 INSERT 로 정상 저장된다")
    void t5c_controlAssignedIdMergeInsertsDeletedRow() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> assignedIdOrderRepository.deleteById(ASSIGNED_ID));
            tx1.commit();

            AssignedIdOrder detached = new AssignedIdOrder(ASSIGNED_ID, "reinserted-A", "reinserted-B");
            tx2.run(() -> assignedIdOrderRepository.save(detached));
            tx2.commit();
        }

        AssignedIdOrder reloaded = actors.callInTx(() -> assignedIdOrderRepository.findById(ASSIGNED_ID).orElseThrow());
        Evidence.note("최종 DB 값: id=%d, fieldA=%s, fieldB=%s",
            reloaded.getId(), reloaded.getFieldA(), reloaded.getFieldB());
        Evidence.note("tx2 SQL: %s", Evidence.sqlOf("tx2"));

        assertThat(reloaded.getFieldA()).isEqualTo("reinserted-A");
        assertThat(reloaded.getFieldB()).isEqualTo("reinserted-B");
        assertThat(Evidence.sqlOf("tx2"))
            .anyMatch(sql -> sql.toLowerCase().startsWith("select"))
            .anyMatch(sql -> sql.toLowerCase().startsWith("insert into lab_classic.classic_order_assigned_id"));
    }
}
