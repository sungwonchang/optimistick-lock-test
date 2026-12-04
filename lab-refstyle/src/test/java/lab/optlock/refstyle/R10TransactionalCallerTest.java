package lab.optlock.refstyle;

import lab.optlock.refstyle.app.SampleOrderAppService;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.ThrowingRunnable;
import lab.optlock.testkit.TxActor;
import org.hibernate.exception.LockAcquisitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R10 — 호출하는 쪽(앱 서비스) 메서드에 {@code @Transactional} 이 있고, 그 안에서 조회 → 수정까지 한다.
 * 이런 메서드를 consumer 와 batch 가 거의 동시에 부르면 어떻게 되는가.
 *
 * <p>{@code @Transactional} 은 "이 메서드를 한 트랜잭션으로 묶는다"일 뿐 호출을 줄 세우지 않는다.
 * 두 호출은 각자 트랜잭션을 열어 동시에 진행하고, 기다림이 생기는 곳은 같은 행에 UPDATE 를 보내는 순간뿐이다.
 */
@LabTest
class R10TransactionalCallerTest extends RefstyleRaceTestSupport {

    private static final int ROUNDS = 200;

    @Autowired
    SampleOrderAppService appService;

    @Test
    @DisplayName("R10-a @Transactional 메서드 둘이 겹치면 뒤쪽은 조회까지 바로 끝내고 UPDATE 에서만 기다렸다가 예외 없이 앞쪽 변경을 덮어쓴다")
    void a_overlappingTransactionalCalls_waitOnlyAtUpdate_thenOverwrite() {
        SampleOrderId id = seedOrder("R10A-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            // consumer 의 호출은 끝났지만 그 트랜잭션은 아직 커밋 전이다(UPDATE 를 보내고 행 잠금을 쥔 상태).
            consumer.call(() -> appService.changeReceiver(id, "consumer-receiver"));
            consumer.flush();

            // batch 는 @Transactional 메서드를 그대로 부른다. 메서드 진입도 조회도 기다리지 않는다.
            PendingStep<SampleOrder> batchCall = batch.start(() -> appService.changeStatus(id, SampleOrderStatus.PREPARING));
            batchCall.awaitBlockedBy(consumer);

            // 기다리는 시점에 batch 는 이미 잠금 없는 SELECT 를 끝냈고 UPDATE 를 보낸 채 멈춰 있다.
            assertThat(sqlOf("batch", "select")).singleElement()
                .satisfies(sql -> assertThat(sql).doesNotContain("for no key update"));
            assertThat(sqlOf("batch", "update")).singleElement()
                .satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
            Evidence.note("batch 는 조회를 끝내고 UPDATE 에서 기다리는 중: %s", sqlOf("batch", "update"));

            consumer.commit();
            SampleOrder returned = batchCall.await();   // 예외 없이 끝난다
            Evidence.note("batch 호출이 돌려준 모델: 수령인=%s, 상태=%s", returned.getReceiverName(), returned.getStatus());
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("PREPARING");
        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 사라졌다").isEqualTo(SEED_RECEIVER);
        assertThat(row.updatedBy()).isEqualTo("batch");
    }

    @Test
    @DisplayName("R10-b @Transactional 메서드를 두 스레드가 200 회 동시에 불러도 예외는 0 건이다(사라진 변경 횟수는 기록)")
    void b_repeatedTransactionalCalls_neverThrow() {
        SampleOrderId id = seedOrder("R10B-0001", SampleOrderStatus.PAID);

        Tally tally = runRounds(id,
            receiver -> appService.changeReceiver(id, receiver),
            () -> appService.changeStatus(id, SampleOrderStatus.PREPARING));

        Evidence.note(tally.describe("R10-b 요약 (@Transactional 만)"));
        tally.recordFailures("R10-b");

        assertThat(tally.failures).as("예외 0 건").isEmpty();
    }

    @Test
    @DisplayName("R10-c 잠가 읽기(대기)로 바꾸면 뒤쪽은 조회에서 기다렸다가 앞쪽이 커밋한 값을 읽어 두 변경이 모두 남는다")
    void c_lockWait_secondCallWaitsAtSelect_thenSeesCommittedRow() {
        SampleOrderId id = seedOrder("R10C-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.actor("batch")) {
            // consumer 가 행을 잠가 읽었다(커밋 전).
            consumer.call(() -> appService.changeReceiverWithLockWait(id, "consumer-receiver"));

            PendingStep<SampleOrder> batchCall =
                batch.start(() -> appService.changeStatusWithLockWait(id, SampleOrderStatus.PREPARING));
            batchCall.awaitBlockedBy(consumer);

            // 이번에는 조회(SELECT … FOR NO KEY UPDATE)에서 기다린다. UPDATE 는 아직 보내지 않았다.
            assertThat(sqlOf("batch", "select")).singleElement()
                .satisfies(sql -> assertThat(sql).contains("for no key update").doesNotContain("nowait"));
            assertThat(sqlOf("batch", "update")).isEmpty();
            Evidence.note("batch 는 조회에서 기다리는 중: %s", sqlOf("batch", "select"));

            consumer.commit();
            SampleOrder returned = batchCall.await();
            Evidence.note("batch 가 기다린 뒤 읽은 값으로 만든 모델: 수령인=%s, 상태=%s", returned.getReceiverName(), returned.getStatus());

            assertThat(returned.getReceiverName()).as("기다린 뒤 consumer 가 커밋한 값을 읽었다").isEqualTo("consumer-receiver");
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.receiverName()).isEqualTo("consumer-receiver");
        assertThat(row.status()).isEqualTo("PREPARING");
    }

    @Test
    @DisplayName("R10-d 잠가 읽기(대기) 메서드는 200 회 동시에 불러도 예외 0 건이고 매 회 두 변경이 모두 남는다")
    void d_repeatedLockWaitCalls_alwaysKeepBothChanges() {
        SampleOrderId id = seedOrder("R10D-0001", SampleOrderStatus.PAID);

        Tally tally = runRounds(id,
            receiver -> appService.changeReceiverWithLockWait(id, receiver),
            () -> appService.changeStatusWithLockWait(id, SampleOrderStatus.PREPARING));

        Evidence.note(tally.describe("R10-d 요약 (잠가 읽기, 대기)"));
        tally.recordFailures("R10-d");

        assertThat(tally.failures).as("예외 0 건").isEmpty();
        assertThat(tally.bothKept).as("매 회 두 변경이 모두 남는다").isEqualTo(ROUNDS);
    }

    @Test
    @DisplayName("R10-e @Transactional(REPEATABLE READ) 메서드를 200 회 동시에 부르면 변경이 조용히 사라지는 일은 없고, 겹친 회차는 한쪽이 직렬화 실패(40001)로 끝난다")
    void e_repeatedRepeatableReadCalls_failInsteadOfLosingUpdates() {
        SampleOrderId id = seedOrder("R10E-0001", SampleOrderStatus.PAID);

        Tally tally = runRounds(id,
            receiver -> appService.changeReceiverRepeatableRead(id, receiver),
            () -> appService.changeStatusRepeatableRead(id, SampleOrderStatus.PREPARING));

        Evidence.note(tally.describe("R10-e 요약 (REPEATABLE READ)"));
        tally.recordFailures("R10-e");

        // 실패는 모두 PostgreSQL 의 직렬화 실패다. 낙관적 락 예외가 아니다.
        assertThat(tally.failures).allSatisfy(failure -> {
            assertThat(ExceptionChain.typesOf(failure)).startsWith(CannotAcquireLockException.class, LockAcquisitionException.class);
            assertThat(ExceptionChain.sqlState(failure)).contains("40001");
            assertThat(failure).hasMessageContaining("could not serialize access due to concurrent update");
        });
        assertThat(tally.silentlyLost).as("예외 없이 변경이 사라진 회차").isZero();
    }

    // --- 반복 경합 ---

    @FunctionalInterface
    private interface ReceiverCall {
        void run(String receiver) throws Exception;
    }

    /**
     * 매 회 행을 준비 값으로 되돌리고, consumer(수령인 변경)와 batch(상태 변경)가 출발선에서 같이 출발해 앱 서비스 메서드를 한 번씩 부른다.
     * 바깥 트랜잭션은 없다 — 메서드의 {@code @Transactional} 이 트랜잭션을 여닫는다.
     */
    private Tally runRounds(SampleOrderId id, ReceiverCall consumerCall, ThrowingRunnable batchCall) {
        Tally tally = new Tally();
        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            for (int round = 1; round <= ROUNDS; round++) {
                if (round == 4) {
                    Evidence.note("4 회차부터는 SQL 로그를 적지 않는다(같은 SQL 의 반복). 결과는 끝의 요약에 모은다");
                    Evidence.pauseSqlLog();
                }
                resetOrder(id);
                String receiver = "consumer-" + round;
                int failuresBefore = tally.failures.size();
                CyclicBarrier start = new CyclicBarrier(2);

                PendingStep<Void> consumerStep = consumer.startRun(together(start, tally.failures, () -> consumerCall.run(receiver)));
                PendingStep<Void> batchStep = batch.startRun(together(start, tally.failures, batchCall));
                consumerStep.await();
                batchStep.await();

                OrderRow row = orderRow(id);
                boolean consumerKept = receiver.equals(row.receiverName());
                boolean batchKept = "PREPARING".equals(row.status());
                boolean failed = tally.failures.size() > failuresBefore;
                if (consumerKept && batchKept) {
                    tally.bothKept++;
                } else if (failed) {
                    tally.rejected++;
                } else {
                    tally.silentlyLost++;
                }
            }
        }
        Evidence.resumeSqlLog();
        return tally;
    }

    private void resetOrder(SampleOrderId id) {
        actors.inTx(() -> {
            var entity = orderRepository.get(id.value());
            entity.setReceiverName(SEED_RECEIVER);
            entity.setStatusCode(SampleOrderStatus.PAID.name());
        });
    }

    /** 출발선에서 상대를 기다렸다가 {@code body} 를 돌린다. {@code body} 가 던진 예외는 모으기만 한다. */
    private static ThrowingRunnable together(CyclicBarrier start, List<Throwable> failures, ThrowingRunnable body) {
        return () -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                body.run();
            } catch (Exception e) {
                failures.add(e);
            }
        };
    }

    private static final class Tally {

        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        /** 두 변경이 모두 남은 회차 */
        int bothKept;
        /** 한쪽이 예외로 거절돼 그 변경이 반영되지 않은 회차 */
        int rejected;
        /** 예외 없이 한쪽 변경이 사라진 회차(lost update) */
        int silentlyLost;

        String describe(String title) {
            return """
                %s — %d 회
                  예외: %d 건
                  두 변경 모두 남음: %d 회
                  예외 없이 한쪽 변경이 사라짐(lost update): %d 회
                  한쪽이 예외로 거절됨: %d 회""".formatted(title, ROUNDS, failures.size(), bothKept, silentlyLost, rejected);
        }

        void recordFailures(String label) {
            for (int i = 0; i < Math.min(2, failures.size()); i++) {
                Evidence.exception(label + " 에서 난 예외 #" + (i + 1), failures.get(i));
            }
        }
    }
}
