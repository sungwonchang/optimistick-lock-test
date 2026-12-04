package lab.optlock.classic;

import jakarta.persistence.EntityManager;
import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T6 — PostgreSQL 에서 같은 값으로 UPDATE 했을 때의 처리 건수와 JPA 변경 감지 동작을 검증한다.
 */
@LabTest
class T6SameValueUpdateRowCountTest {

    @Autowired
    TxActors actors;

    @Autowired
    EntityManager entityManager;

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
    @DisplayName("T6-a: PostgreSQL 네이티브 UPDATE 로 같은 값을 두 번 덮어써도 매치된 행을 세므로 둘 다 1 건을 돌려준다")
    void t6a_nativeUpdateSameValueReturnsOneTwice() {
        int firstCount;
        int secondCount;
        try (TxActor tx1 = actors.begin("tx1")) {
            firstCount = tx1.call(() -> entityManager
                .createNativeQuery("update lab_classic.classic_order set field_a = field_a where id = :id")
                .setParameter("id", orderId)
                .executeUpdate());
            secondCount = tx1.call(() -> entityManager
                .createNativeQuery("update lab_classic.classic_order set field_a = field_a where id = :id")
                .setParameter("id", orderId)
                .executeUpdate());
            tx1.commit();
        }

        Evidence.note("네이티브 동일 값 UPDATE 처리 건수: 1회=%d, 2회=%d", firstCount, secondCount);
        assertThat(firstCount).isEqualTo(1);
        assertThat(secondCount).isEqualTo(1);
        assertThat(Evidence.sqlOf("tx1"))
            .filteredOn(sql -> sql.toLowerCase().startsWith("update"))
            .hasSize(2);
    }

    @Test
    @DisplayName("T6-b: 엔티티에 같은 값을 다시 set 하고 커밋하면 변경 감지가 UPDATE SQL 을 아예 보내지 않는다")
    void t6b_dirtyCheckingSkipsUpdateForSameValue() {
        try (TxActor tx1 = actors.begin("tx1")) {
            ClassicOrder inTx1 = tx1.call(() -> orderRepository.findById(orderId).orElseThrow());
            tx1.run(() -> inTx1.setFieldA("init-A"));
            tx1.commit();
        }

        ClassicOrder result = actors.callInTx(() -> orderRepository.findById(orderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());
        Evidence.note("tx1 SQL 목록: %s", Evidence.sqlOf("tx1"));

        assertThat(result.getFieldA()).isEqualTo("init-A");
        assertThat(result.getFieldB()).isEqualTo("init-B");
        assertThat(Evidence.sqlOf("tx1"))
            .anyMatch(sql -> sql.toLowerCase().startsWith("select"))
            .noneMatch(sql -> sql.toLowerCase().startsWith("update"));
    }

    @Test
    @DisplayName("T6-c: fieldB 만 바꾸면 전 컬럼 UPDATE 에 같은 값의 fieldA 도 실려 가지만 1 건 처리되어 예외 없이 커밋된다")
    void t6c_fullColumnUpdateIncludesUnchangedFieldA() {
        try (TxActor tx1 = actors.begin("tx1")) {
            ClassicOrder inTx1 = tx1.call(() -> orderRepository.findById(orderId).orElseThrow());
            tx1.run(() -> inTx1.setFieldB("changed-B"));
            tx1.commit();
        }

        ClassicOrder result = actors.callInTx(() -> orderRepository.findById(orderId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s", result.getFieldA(), result.getFieldB());

        List<String> tx1Updates = Evidence.sqlOf("tx1").stream()
            .filter(sql -> sql.toLowerCase().startsWith("update"))
            .toList();
        assertThat(tx1Updates).hasSize(1);
        assertThat(tx1Updates.getFirst())
            .contains("field_a=?")
            .contains("field_b=?")
            .endsWith("where id=?");
        assertThat(result.getFieldA()).isEqualTo("init-A");
        assertThat(result.getFieldB()).isEqualTo("changed-B");
    }
}
