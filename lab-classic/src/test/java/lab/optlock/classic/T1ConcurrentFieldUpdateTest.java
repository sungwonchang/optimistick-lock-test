package lab.optlock.classic;

import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.entity.DynamicUpdateOrder;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.classic.repository.DynamicUpdateOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1 — {@code @Version} 없는 엔티티에서 서로 다른 필드 또는 같은 필드를 동시에 수정할 때의 동작 검증.
 */
@LabTest
class T1ConcurrentFieldUpdateTest {

    @Autowired
    TxActors actors;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    @Autowired
    DynamicUpdateOrderRepository dynamicUpdateOrderRepository;

    private Long orderId;
    private Long dynamicOrderId;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            dynamicUpdateOrderRepository.deleteAllInBatch();

            orderId = orderRepository.save(new ClassicOrder("init-A", "init-B")).getId();
            dynamicOrderId = dynamicUpdateOrderRepository.save(new DynamicUpdateOrder("init-A", "init-B")).getId();
        });
    }

    @Test
    @DisplayName("T1-a: 서로 다른 필드를 순차 커밋하면 예외 없이 나중 UPDATE 가 전 컬럼을 덮어써 lost update 가 발생한다")
    void t1a_differentFieldsLostUpdate() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx1 = tx1.call(() -> orderRepository.findById(orderId).orElseThrow());
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            tx2.commit();
        }

        ClassicOrder result = actors.callInTx(() -> orderRepository.findById(orderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        assertThat(result.getFieldA()).isEqualTo("init-A");
        assertThat(result.getFieldB()).isEqualTo("tx2-B");

        List<String> tx2Updates = Evidence.sqlOf("tx2").stream()
            .filter(sql -> sql.toLowerCase().startsWith("update"))
            .toList();
        assertThat(tx2Updates).hasSize(1);
        String tx2UpdateSql = tx2Updates.getFirst();
        Evidence.note("tx2 UPDATE SQL: %s", tx2UpdateSql);
        assertThat(tx2UpdateSql)
            .contains("field_a=?")
            .contains("field_b=?")
            .endsWith("where id=?");
    }

    @Test
    @DisplayName("T1-b: tx1 이 UPDATE 를 flush 해 행 잠금을 쥔 채 tx2 가 커밋하면 잠금 대기 후 예외 없이 커밋되며 lost update 가 발생한다")
    void t1b_overlappingFlushWaitAndCommit() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx1 = tx1.call(() -> orderRepository.findById(orderId).orElseThrow());
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.flush();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            PendingStep<Void> tx2Commit = tx2.startCommit();
            tx2Commit.awaitBlockedBy(tx1);

            tx1.commit();
            tx2Commit.await();
        }

        ClassicOrder result = actors.callInTx(() -> orderRepository.findById(orderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        assertThat(result.getFieldA()).isEqualTo("init-A");
        assertThat(result.getFieldB()).isEqualTo("tx2-B");
        assertThat(Evidence.sqlOf("tx2"))
            .anyMatch(sql -> sql.toLowerCase().startsWith("update") && sql.endsWith("where id=?"));
    }

    @Test
    @DisplayName("T1-c: 양쪽이 같은 필드를 수정해도 예외가 나지 않고 나중에 커밋한 값이 남는다")
    void t1c_sameFieldConcurrentUpdate() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            ClassicOrder inTx1 = tx1.call(() -> orderRepository.findById(orderId).orElseThrow());
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(orderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-A"));
            tx2.commit();
        }

        ClassicOrder result = actors.callInTx(() -> orderRepository.findById(orderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        assertThat(result.getFieldA()).isEqualTo("tx2-A");
        assertThat(result.getFieldB()).isEqualTo("init-B");
    }

    @Test
    @DisplayName("T1-d: @DynamicUpdate 엔티티에서 서로 다른 필드를 수정하면 변경 컬럼만 SET 되어 lost update 가 사라진다")
    void t1d_dynamicUpdatePreventsLostUpdate() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            DynamicUpdateOrder inTx1 = tx1.call(() -> dynamicUpdateOrderRepository.findById(dynamicOrderId).orElseThrow());
            DynamicUpdateOrder inTx2 = tx2.call(() -> dynamicUpdateOrderRepository.findById(dynamicOrderId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            tx2.commit();
        }

        DynamicUpdateOrder result = actors.callInTx(() -> dynamicUpdateOrderRepository.findById(dynamicOrderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        assertThat(result.getFieldA()).isEqualTo("tx1-A");
        assertThat(result.getFieldB()).isEqualTo("tx2-B");

        List<String> tx2Updates = Evidence.sqlOf("tx2").stream()
            .filter(sql -> sql.toLowerCase().startsWith("update"))
            .toList();
        assertThat(tx2Updates).hasSize(1);
        String tx2UpdateSql = tx2Updates.getFirst();
        Evidence.note("tx2 UPDATE SQL: %s", tx2UpdateSql);
        assertThat(tx2UpdateSql)
            .contains("field_b=?")
            .doesNotContain("field_a=")
            .endsWith("where id=?");
    }
}
