package lab.optlock.refstyle;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.variant.dynamicupdate.entity.SampleOrderDynamicEntity;
import lab.optlock.refstyle.variant.dynamicupdate.repository.SampleOrderDynamicRepository;
import lab.optlock.refstyle.variant.dynamicupdate.service.SampleOrderDynamicService;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.PendingStep;
import lab.optlock.testkit.ThrowingRunnable;
import lab.optlock.testkit.TxActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R9 — 대조군: 참조 방식 주문 층에 {@code @DynamicUpdate} 만 더하면 R1 의 lost update 가 사라지는가.
 *
 * <p>{@code @DynamicUpdate} 는 변경 감지가 "바뀌었다"고 본 컬럼만 SET 한다. 참조 방식의 {@code update} 는 새로 읽은 엔티티에 모델 값을
 * 수정 가능한 컬럼 전부 덮어쓰므로, 모델이 엔티티보다 오래됐으면 그 오래된 값도 "바뀐 컬럼"이 된다. 그래서 결과가 각본에 따라 갈린다.
 * 각본은 R1-a · R1-b · R1-d 와 같고, 서비스만 {@link SampleOrderDynamicService} 로 바꿨다.
 */
@LabTest
class R9DynamicUpdateVariantTest extends RefstyleRaceTestSupport {

    private static final String TABLE_UPDATE = "update lab_ref.sample_order_dynamic set ";

    @Autowired
    SampleOrderDynamicService dynamicService;

    @Autowired
    SampleOrderDynamicRepository dynamicRepository;

    @BeforeEach
    void cleanDynamicTable() {
        actors.inTx(() -> dynamicRepository.deleteAllInBatch());
    }

    @Test
    @DisplayName("R9-a(R1-a 각본) @DynamicUpdate 여도 batch 가 미리 받아 둔 모델의 옛 수령인이 '바뀐 컬럼'으로 SET 되어 consumer 의 변경을 예외 없이 덮어쓴다")
    void a_modelRoundTrip_staleColumnIsDirty_lostUpdateRemains() {
        SampleOrderId id = seedDynamicOrder("R9A-0001");

        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            SampleOrder consumerModel = consumer.call(() -> dynamicService.get(id));
            SampleOrder batchModel = batch.call(() -> dynamicService.get(id));
            Evidence.note("consumer · batch 가 모델을 받아 둠: 수령인=%s, 상태=%s", batchModel.getReceiverName(), batchModel.getStatus());

            consumer.call(() -> dynamicService.update(consumerModel.toBuilder().receiverName("consumer-receiver").build()));
            Evidence.note("consumer update 커밋 직후 행: %s", dynamicRow(id));

            // batch 의 update 는 새 트랜잭션에서 최신 행(수령인 = consumer 값)을 읽고, 옛 수령인을 든 모델로 덮어쓴다.
            batch.call(() -> dynamicService.update(batchModel.toBuilder().status(SampleOrderStatus.PREPARING).build()));
        }

        OrderRow row = dynamicRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.status()).isEqualTo("PREPARING");
        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 batch 의 옛 값으로 덮였다").isEqualTo(SEED_RECEIVER);
        assertThat(row.updatedBy()).isEqualTo("batch");

        // 바뀐 컬럼만 SET 하지만, 옛 수령인도 '바뀐 컬럼'이라 SET 절에 들어간다.
        assertThat(sqlOf("consumer", "update")).containsExactly(
            TABLE_UPDATE + "receiver_name=?,updated_at=?,updated_by=? where order_no=?");
        assertThat(sqlOf("batch", "update")).containsExactly(
            TABLE_UPDATE + "receiver_name=?,status_code=?,updated_at=?,updated_by=? where order_no=?");
    }

    @Test
    @DisplayName("R9-b(R1-b 각본) 두 바깥 트랜잭션이 겹치면 batch 의 모델과 엔티티가 같은 시점 값이라 상태만 SET 되어, batch 가 기다렸다 커밋해도 두 변경이 모두 남는다")
    void b_overlappingUpdates_onlyChangedColumnSet_bothChangesKept() {
        SampleOrderId id = seedDynamicOrder("R9B-0001");

        try (TxActor consumer = actors.begin("consumer"); TxActor batch = actors.begin("batch")) {
            consumer.call(() -> dynamicService.update(dynamicService.get(id).toBuilder().receiverName("consumer-receiver").build()));
            batch.call(() -> dynamicService.update(dynamicService.get(id).toBuilder().status(SampleOrderStatus.PREPARING).build()));

            consumer.flush();                                   // consumer 의 UPDATE 가 나가고 행 잠금을 쥔다
            PendingStep<Void> batchCommit = batch.startCommit(); // batch 의 UPDATE 는 그 잠금을 기다린다
            batchCommit.awaitBlockedBy(consumer);

            consumer.commit();
            batchCommit.await();                                // 예외 없이 끝난다
        }

        OrderRow row = dynamicRow(id);
        Evidence.note("최종 행: %s", row);

        assertThat(row.receiverName()).as("consumer 의 수령인 변경이 남았다").isEqualTo("consumer-receiver");
        assertThat(row.status()).as("batch 의 상태 변경도 남았다").isEqualTo("PREPARING");
        assertThat(row.updatedBy()).isEqualTo("batch");

        assertThat(sqlOf("consumer", "update")).containsExactly(
            TABLE_UPDATE + "receiver_name=?,updated_at=?,updated_by=? where order_no=?");
        assertThat(sqlOf("batch", "update")).containsExactly(
            TABLE_UPDATE + "status_code=?,updated_at=?,updated_by=? where order_no=?");
    }

    @Test
    @DisplayName("R9-c(R1-d 각본) 바깥 트랜잭션 없이 두 스레드가 같은 주문의 다른 컬럼을 동시에 update 하기를 200 회 반복해도 예외는 0 건이다(두 변경이 모두 남은 · 한쪽이 사라진 횟수는 기록)")
    void c_repeatedConcurrentUpdates_neverThrow() {
        SampleOrderId id = seedDynamicOrder("R9C-0001");
        int rounds = 200;

        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        int bothKept = 0;
        int consumerLost = 0;
        int batchLost = 0;
        int lastWriterConsumer = 0;
        int lastWriterBatch = 0;
        List<Integer> bothKeptRounds = new ArrayList<>();

        try (TxActor consumer = actors.actor("consumer"); TxActor batch = actors.actor("batch")) {
            for (int round = 1; round <= rounds; round++) {
                if (round == 4) {
                    Evidence.note("4 회차부터는 SQL 로그를 적지 않는다(같은 SQL 의 반복). 결과는 끝의 요약에 모은다");
                    Evidence.pauseSqlLog();
                }
                resetDynamicOrder(id);
                String receiver = "consumer-" + round;
                CyclicBarrier start = new CyclicBarrier(2);

                // 각자 서비스 트랜잭션으로 조회 → 사본 → update. 출발선(barrier)에서 같이 출발한다.
                PendingStep<Void> consumerStep = consumer.startRun(together(start, failures, () -> {
                    SampleOrder model = dynamicService.get(id);
                    dynamicService.update(model.toBuilder().receiverName(receiver).build());
                }));
                PendingStep<Void> batchStep = batch.startRun(together(start, failures, () -> {
                    SampleOrder model = dynamicService.get(id);
                    dynamicService.update(model.toBuilder().status(SampleOrderStatus.PREPARING).build());
                }));
                consumerStep.await();
                batchStep.await();

                OrderRow row = dynamicRow(id);
                boolean consumerKept = receiver.equals(row.receiverName());
                boolean batchKept = "PREPARING".equals(row.status());
                if (consumerKept && batchKept) {
                    bothKept++;
                    bothKeptRounds.add(round);
                } else if (!consumerKept) {
                    consumerLost++;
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
                R9-c 요약 (%d 회, @DynamicUpdate)
                  예외: %d 건
                  두 변경 모두 남음: %d 회
                  consumer 의 수령인 변경이 사라짐: %d 회
                  batch 의 상태 변경이 사라짐: %d 회
                  마지막에 쓴 쪽(updated_by): consumer %d 회, batch %d 회
                  두 변경이 모두 남은 회차: %s""",
            rounds, failures.size(), bothKept, consumerLost, batchLost, lastWriterConsumer, lastWriterBatch, bothKeptRounds);
        for (int i = 0; i < Math.min(3, failures.size()); i++) {
            Evidence.exception("R9-c 에서 난 예외 #" + (i + 1), failures.get(i));
        }

        assertThat(failures).as("예외 0 건: %s", failures.stream().map(ExceptionChain::typeNamesOf).toList()).isEmpty();
    }

    /** 대조군 테이블에 주문 한 건을 넣는다(상태 = 결제 완료, 수령인 = {@link #SEED_RECEIVER}). */
    private SampleOrderId seedDynamicOrder(String orderNo) {
        SampleOrderId id = new SampleOrderId(orderNo);
        actors.inTx(() -> dynamicService.create(orderModel(id, SampleOrderStatus.PAID, SEED_RECEIVER)));
        return id;
    }

    /** 대조군 테이블의 행을 새 트랜잭션에서 다시 읽는다. 없으면 {@code null}. */
    private OrderRow dynamicRow(SampleOrderId id) {
        return actors.callInTx(() -> dynamicRepository.findById(id.value()).map(R9DynamicUpdateVariantTest::rowOf).orElse(null));
    }

    private static OrderRow rowOf(SampleOrderDynamicEntity entity) {
        return new OrderRow(entity.getStatusCode(), entity.getReceiverName(), entity.getDeliveryMemo(),
            entity.getMemberNo(), entity.getCreatedBy(), entity.getUpdatedBy());
    }

    /** 매 회 시작 전에 수령인 · 상태를 준비 값으로 되돌린다. */
    private void resetDynamicOrder(SampleOrderId id) {
        actors.inTx(() -> {
            var entity = dynamicRepository.get(id.value());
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
