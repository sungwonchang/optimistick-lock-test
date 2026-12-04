package lab.optlock.classic;

import lab.optlock.classic.entity.ClassicOrder;
import lab.optlock.classic.entity.VersionedOrder;
import lab.optlock.classic.repository.ClassicOrderLineRepository;
import lab.optlock.classic.repository.ClassicOrderRepository;
import lab.optlock.classic.repository.VersionedOrderRepository;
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
 * T9 — {@code @Version} 대조군: 진짜 버전 충돌 예외와 {@code @Version} 없는 삭제 행 수정(T2-a) 예외를 나란히 비교한다.
 */
@LabTest
class T9VersionControlComparisonTest {

    private static final String EXPECTED_PREFIX =
        "Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)";

    @Autowired
    TxActors actors;

    @Autowired
    VersionedOrderRepository versionedOrderRepository;

    @Autowired
    ClassicOrderRepository orderRepository;

    @Autowired
    ClassicOrderLineRepository orderLineRepository;

    private Long versionedId;
    private Long unversionedId;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            orderLineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            versionedOrderRepository.deleteAllInBatch();

            versionedId = versionedOrderRepository.save(new VersionedOrder("init-A", "init-B")).getId();
            unversionedId = orderRepository.save(new ClassicOrder("init-A", "init-B")).getId();
        });
    }

    @Test
    @DisplayName("T9-a: @Version 엔티티에서 T1-a 각본을 실행하면 WHERE 에 version=? 이 붙어 버전 충돌 예외가 나고 lost update 를 막는다")
    void t9a_versionedEntityConcurrentUpdateConflict() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            VersionedOrder inTx1 = tx1.call(() -> versionedOrderRepository.findById(versionedId).orElseThrow());
            VersionedOrder inTx2 = tx2.call(() -> versionedOrderRepository.findById(versionedId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            Throwable thrown = Evidence.capture("tx2 커밋 (@Version 충돌)", tx2::commit);

            assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class);
            assertThat(thrown)
                .hasMessageContaining(EXPECTED_PREFIX)
                .hasMessageContaining("update lab_classic.classic_order_versioned set field_a=?,field_b=?,version=? where id=? and version=?")
                .hasMessageContaining("lab.optlock.classic.entity.VersionedOrder with id '" + versionedId + "'");
            assertThat(ExceptionChain.sqlState(thrown)).isEmpty();
            assertThat(Evidence.sqlOf("tx2"))
                .anyMatch(sql -> sql.equals(
                    "update lab_classic.classic_order_versioned set field_a=?,field_b=?,version=? where id=? and version=?"));
        }

        VersionedOrder result = actors.callInTx(() -> versionedOrderRepository.findById(versionedId).orElseThrow());
        Evidence.note("최종 DB 값: fieldA=%s, fieldB=%s, version=%d",
            result.getFieldA(), result.getFieldB(), result.getVersion());
        assertThat(result.getFieldA()).isEqualTo("tx1-A");
        assertThat(result.getFieldB()).isEqualTo("init-B");
        assertThat(result.getVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("T9-b: @Version 충돌과 @Version 없는 삭제 행 수정(T2-a)은 예외 클래스 체인과 메시지 틀이 완전히 같고, Hibernate 7.4 에서는 메시지에 포함된 SQL 의 WHERE 절만 다르다")
    void t9b_compareVersionConflictAndVersionlessDeletedRowException() {
        Throwable versionConflict;
        try (TxActor tx1 = actors.begin("tx1-ver"); TxActor tx2 = actors.begin("tx2-ver")) {
            VersionedOrder inTx1 = tx1.call(() -> versionedOrderRepository.findById(versionedId).orElseThrow());
            VersionedOrder inTx2 = tx2.call(() -> versionedOrderRepository.findById(versionedId).orElseThrow());

            tx1.run(() -> inTx1.setFieldA("tx1-A"));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldB("tx2-B"));
            versionConflict = Evidence.capture("버전 충돌 (@Version)", tx2::commit);
        }

        Throwable deletedRowUpdate;
        try (TxActor tx1 = actors.begin("tx1-del"); TxActor tx2 = actors.begin("tx2-del")) {
            ClassicOrder inTx2 = tx2.call(() -> orderRepository.findById(unversionedId).orElseThrow());

            tx1.run(() -> orderRepository.deleteById(unversionedId));
            tx1.commit();

            tx2.run(() -> inTx2.setFieldA("tx2-after-delete"));
            deletedRowUpdate = Evidence.capture("삭제 행 수정 (@Version 없음)", tx2::commit);
        }

        // 클래스 체인과 메시지 접두/서식 나란히 기록
        String versionMsg = versionConflict.getMessage();
        String deletedMsg = deletedRowUpdate.getMessage();
        String versionTemplate = normalizeSqlAndEntity(versionMsg);
        String deletedTemplate = normalizeSqlAndEntity(deletedMsg);

        Evidence.note("비교 [예외 체인] @Version=%s | @Version없음=%s",
            ExceptionChain.typeNamesOf(versionConflict), ExceptionChain.typeNamesOf(deletedRowUpdate));
        Evidence.note("비교 [원본 메시지] @Version=%s", versionMsg);
        Evidence.note("비교 [원본 메시지] @Version없음=%s", deletedMsg);
        Evidence.note("비교 [SQL·엔티티 치환 서식] @Version=%s | @Version없음=%s", versionTemplate, deletedTemplate);

        // 1) 예외 체인 클래스 3단계가 완전히 같다.
        assertThat(ExceptionChain.typesOf(versionConflict))
            .containsExactly(
                ObjectOptimisticLockingFailureException.class,
                StaleObjectStateException.class,
                StaleStateException.class)
            .isEqualTo(ExceptionChain.typesOf(deletedRowUpdate));

        // 2) 오류 문구 서식(SQL 과 엔티티 식별자를 제외한 틀)도 완전히 같다 — 문구만으로는 '버전 충돌'과 '0건 처리'를 말로 구분하지 않는다.
        assertThat(versionTemplate).isEqualTo(deletedTemplate);
        assertThat(versionMsg).startsWith(EXPECTED_PREFIX);
        assertThat(deletedMsg).startsWith(EXPECTED_PREFIX);

        // 3) 다만 Hibernate 7.4.15 는 메시지의 대괄호 [...] 안에 실제 SQL 을 포함하므로, SQL 의 WHERE 절 유무로 @Version 사용 여부는 드러난다.
        assertThat(versionMsg).contains("where id=? and version=?]");
        assertThat(deletedMsg).contains("where id=?]").doesNotContain("version=?");
    }

    private static String normalizeSqlAndEntity(String message) {
        return message
            .replaceAll("\\[update [^\\]]+\\]", "[<SQL>]")
            .replaceAll("for entity \\[[^\\]]+\\]", "for entity [<ENTITY>]");
    }
}
