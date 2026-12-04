package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.ThrowingRunnable;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R1 — 같은 주문 행을 consumer 와 batch 가 층 서비스 {@code SampleOrderService.update} 로 고친다(잠금 없음).
 *
 * <p>{@code update} 는 "조회 → 매퍼로 수정 가능한 컬럼 전부 덮어쓰기 → 변경 감지 UPDATE" 이고 {@code @Version} 이 없으므로
 * UPDATE 의 WHERE 절은 키뿐이다. 낙관적 락 예외가 날 자리가 없다.
 */
@LabTest
class R1LayerServiceUpdateRaceTest extends RefstyleRaceTestSupport {

    @Test
    @DisplayName("R1-a 두 update 가 겹치지 않아도 batch 가 미리 받아 둔 모델의 옛 수령인이 consumer 의 변경을 예외 없이 덮어쓴다")
    void a_modelRoundTrip_overwritesEarlierCommitWithoutException() {
        SampleOrderId id = seedOrder("R1A-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            // 양쪽이 각자 모델을 받아 둔다(서비스 트랜잭션은 조회 직후 끝난다).
            SampleOrder consumerModel = consumer.call(() -> orderService.get(id));
            SampleOrder batchModel = batch.call(() -> orderService.get(id));
            Evidence.note("consumer · batch 가 모델을 받아 둠: 수령인=%s, 상태=%s", batchModel.getReceiverName(), batchModel.getStatus());

            // consumer 가 수령인만 바꾼 사본으로 update — 서비스 트랜잭션이 커밋된다.
            consumer.call(() -> orderService.update(consumerModel.toBuilder().receiverName("consumer-receiver").build()));
            Evidence.note("consumer update 커밋 직후 행: %s", orderRow(id));

            // batch 가 상태만 바꾼 사본으로 update — 모델에는 consumer 가 바꾸기 전의 수령인이 들어 있다.
            batch.call(() -> orderService.update(batchModel.toBuilder().status(SampleOrderStatus.PREPARING).build()));
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("PREPARING");
        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 batch 의 옛 값으로 덮였다").isEqualTo(SEED_RECEIVER);
        assertThat(row.updatedBy()).isEqualTo("batch");

        // batch 의 UPDATE 는 수정 가능한 컬럼 전부를 쓰고, WHERE 절은 키뿐이다(버전 조건 없음).
        assertThat(sqlOf("batch", "update")).singleElement().satisfies(sql -> assertThat(sql)
            .startsWith("update lab_ref.sample_order set ")
            .contains("receiver_name=?", "status_code=?")
            .endsWith("where order_no=?"));
    }

    @Test
    @DisplayName("R1-b 두 트랜잭션이 겹치면 batch 의 UPDATE 는 consumer 의 커밋을 기다렸다가 예외 없이 성공하고 consumer 의 변경을 덮어쓴다")
    void b_overlappingUpdates_secondWaitsThenSucceeds() {
        SampleOrderId id = seedOrder("R1B-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            // 둘 다 바깥 트랜잭션 안에서 조회 → update(아직 UPDATE 는 안 나간다).
            consumer.call(() -> orderService.update(orderService.get(id).toBuilder().receiverName("consumer-receiver").build()));
            batch.call(() -> orderService.update(orderService.get(id).toBuilder().status(SampleOrderStatus.PREPARING).build()));

            consumer.flush();                                   // consumer 의 UPDATE 가 나가고 행 잠금을 쥔다
            PendingStep<Void> batchCommit = batch.startCommit(); // batch 의 UPDATE 는 그 잠금을 기다린다
            batchCommit.awaitBlockedBy(consumer);

            consumer.commit();
            batchCommit.await();                                // 예외 없이 끝난다
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("PREPARING");
        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 사라졌다").isEqualTo(SEED_RECEIVER);
        assertThat(row.updatedBy()).isEqualTo("batch");
        assertThat(sqlOf("batch", "update")).singleElement().satisfies(sql -> assertThat(sql).endsWith("where order_no=?"));
    }

    @Test
    @DisplayName("R1-c 같은 컬럼(수령인)을 양쪽이 겹쳐 바꾸면 예외 없이 나중에 커밋한 batch 의 값이 남는다")
    void c_sameColumn_lastCommitWins() {
        SampleOrderId id = seedOrder("R1C-0001", SampleOrderStatus.PAID);

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.call(() -> orderService.update(orderService.get(id).toBuilder().receiverName("consumer-receiver").build()));
            batch.call(() -> orderService.update(orderService.get(id).toBuilder().receiverName("batch-receiver").build()));

            consumer.flush();
            PendingStep<Void> batchCommit = batch.startCommit();
            batchCommit.awaitBlockedBy(consumer);

            consumer.commit();
            batchCommit.await();
        }

        OrderRow row = orderRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.receiverName()).isEqualTo("batch-receiver");
        assertThat(row.status()).isEqualTo("PAID");
        assertThat(row.updatedBy()).isEqualTo("batch");
    }

    @Test
    @DisplayName("R1-d 바깥 트랜잭션 없이 두 스레드가 같은 주문의 다른 컬럼을 동시에 update 하기를 200 회 반복해도 예외는 0 건이다(사라진 변경 횟수는 기록)")
    void d_repeatedConcurrentUpdates_neverThrow() {
        SampleOrderId id = seedOrder("R1D-0001", SampleOrderStatus.PAID);
        int rounds = 200;

        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        int bothKept = 0;
        int consumerLost = 0;
        int batchLost = 0;
        int lastWriterConsumer = 0;
        int lastWriterBatch = 0;
        List<Integer> consumerLostRounds = new ArrayList<>();

        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            for (int round = 1; round <= rounds; round++) {
                if (round == 4) {
                    Evidence.note("4 회차부터는 SQL 로그를 적지 않는다(같은 SQL 의 반복). 결과는 끝의 요약에 모은다");
                    Evidence.pauseSqlLog();
                }
                resetOrder(id);
                String receiver = "consumer-" + round;
                CyclicBarrier start = new CyclicBarrier(2);

                // 각자 서비스 트랜잭션으로 조회 → 사본 → update. 출발선(barrier)에서 같이 출발한다.
                PendingStep<Void> consumerStep = consumer.startRun(together(start, failures, () -> {
                    SampleOrder model = orderService.get(id);
                    orderService.update(model.toBuilder().receiverName(receiver).build());
                }));
                PendingStep<Void> batchStep = batch.startRun(together(start, failures, () -> {
                    SampleOrder model = orderService.get(id);
                    orderService.update(model.toBuilder().status(SampleOrderStatus.PREPARING).build());
                }));
                consumerStep.await();
                batchStep.await();

                OrderRow row = orderRow(id);
                boolean consumerKept = receiver.equals(row.receiverName());
                boolean batchKept = "PREPARING".equals(row.status());
                if (consumerKept && batchKept) {
                    bothKept++;
                } else if (!consumerKept) {
                    consumerLost++;
                    consumerLostRounds.add(round);
                } else {
                    batchLost++;
                }
                if ("consumer".equals(row.updatedBy())) {
                    lastWriterConsumer++;
                } else if ("batch".equals(row.updatedBy())) {
                    lastWriterBatch++;
                }
            }
        }
        Evidence.resumeSqlLog();

        Evidence.note("""
                R1-d 요약 (%d 회)
                  예외: %d 건
                  두 변경 모두 남음: %d 회
                  consumer 의 수령인 변경이 사라짐: %d 회
                  batch 의 상태 변경이 사라짐: %d 회
                  마지막에 쓴 쪽(updated_by): consumer %d 회, batch %d 회
                  consumer 변경이 사라진 회차: %s""",
            rounds, failures.size(), bothKept, consumerLost, batchLost, lastWriterConsumer, lastWriterBatch, consumerLostRounds);
        for (int i = 0; i < Math.min(3, failures.size()); i++) {
            Evidence.exception("R1-d 에서 난 예외 #" + (i + 1), failures.get(i));
        }

        assertThat(failures).as("예외 0 건: %s", failures.stream().map(ExceptionChain::typeNamesOf).toList()).isEmpty();
    }

    /** 매 회 시작 전에 수령인 · 상태를 준비 값으로 되돌린다. */
    private void resetOrder(SampleOrderId id) {
        actors.inTx(() -> {
            var entity = orderRepository.get(id.value());
            entity.setReceiverName(SEED_RECEIVER);
            entity.setStatusCode(SampleOrderStatus.PAID.name());
        });
    }

    /** 출발선에서 상대를 기다렸다가 {@code body} 를 돌린다. {@code body} 가 던진 예외는 세기만 한다. */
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
}
