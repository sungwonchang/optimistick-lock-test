package lab.optlock.support.selftest;

import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.TxActor;
import lab.optlock.testkit.TxActors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectRetrievalFailureException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 테스트 도구가 약속대로 동작하는지 확인한다. 도구 사용법의 견본이기도 하다.
 */
@LabTest
class TestKitSelfTest {

    private static final long ID = 1L;

    @Autowired
    TxActors actors;

    @Autowired
    ProbeRepository repository;

    @BeforeEach
    void prepare() {
        actors.inTx(() -> {
            repository.deleteAllInBatch();
            repository.save(new ProbeEntity(ID, "init"));
        });
    }

    @Test
    @DisplayName("tx1 이 수정하고 커밋하지 않은 행을 tx2 가 수정하면 tx1 의 커밋까지 기다린다 — 대기를 DB 에서 확인한다")
    void secondUpdateWaitsForTheFirstTransaction() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> repository.get(ID).setNote("from-tx1"));
            tx2.run(() -> repository.get(ID).setNote("from-tx2"));

            tx1.flush();                                    // tx1 의 UPDATE 가 나가고 행 잠금을 쥔다
            PendingStep<Void> tx2Flush = tx2.startFlush();  // tx2 의 UPDATE 는 그 잠금을 기다린다
            tx2Flush.awaitBlockedBy(tx1);

            tx1.commit();
            tx2Flush.await();
            tx2.commit();
        }

        String note = actors.callInTx(() -> repository.get(ID).getNote());
        Evidence.note("최종 값: %s", note);

        assertThat(note).isEqualTo("from-tx2");
        assertThat(Evidence.sqlOf("tx1")).anyMatch(sql -> sql.startsWith("update"));
        assertThat(Evidence.sqlOf("tx2")).anyMatch(sql -> sql.startsWith("update"));
    }

    @Test
    @DisplayName("Evidence.capture 는 던져진 예외를 돌려주고 체인을 증거에 남긴다")
    void captureReturnsTheThrownException() {
        Throwable thrown = Evidence.capture("없는 행 get", () -> repository.get(999L));

        assertThat(thrown).isInstanceOf(ObjectRetrievalFailureException.class);
        assertThat(ExceptionChain.typesOf(thrown)).first().isEqualTo(ObjectRetrievalFailureException.class);
    }

    @Test
    @DisplayName("getForUpdate 는 다른 트랜잭션이 잠근 행에서 기다리지 않고 실패한다 (NOWAIT, SQLState 55P03)")
    void getForUpdateFailsFastOnLockedRow() {
        try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
            tx1.run(() -> repository.getForUpdate(ID));

            Throwable thrown = Evidence.capture("tx2 getForUpdate", () -> tx2.run(() -> repository.getForUpdate(ID)));

            assertThat(ExceptionChain.sqlState(thrown)).contains("55P03");
            assertThat(Evidence.sqlOf("tx2")).anyMatch(sql -> sql.contains("for no key update") && sql.contains("nowait"));
        }
    }
}
