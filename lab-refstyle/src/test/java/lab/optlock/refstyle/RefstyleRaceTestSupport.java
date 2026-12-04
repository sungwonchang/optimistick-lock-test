package lab.optlock.refstyle;

import lab.optlock.refstyle.memo.model.SampleMemo;
import lab.optlock.refstyle.memo.repository.SampleMemoRepository;
import lab.optlock.refstyle.memo.service.SampleMemoService;
import lab.optlock.refstyle.order.business.service.SampleOrderDomainService;
import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorder.repository.SampleOrderRepository;
import lab.optlock.refstyle.order.sampleorder.service.SampleOrderService;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntity;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntityId;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.refstyle.order.sampleorderline.repository.SampleOrderLineRepository;
import lab.optlock.refstyle.order.sampleorderline.service.SampleOrderLineService;
import lab.optlock.testkit.Evidence;
import lab.optlock.testkit.ExceptionChain;
import lab.optlock.testkit.TxActors;
import org.hibernate.StaleObjectStateException;
import org.hibernate.StaleStateException;
import org.hibernate.exception.LockTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R1~R8 시나리오가 함께 쓰는 준비 · 확인 도구.
 *
 * <p>각본의 호출은 테스트가 서비스(층 서비스 · 도메인 서비스)로 한다. 이 클래스는 리포지토리로 테이블을 비우고,
 * 준비 데이터를 넣고, 끝난 뒤 행을 새 트랜잭션에서 다시 읽는 일만 한다.
 */
abstract class RefstyleRaceTestSupport {

    /** 준비 데이터의 수령인 */
    protected static final String SEED_RECEIVER = "seed-receiver";

    /** 준비 데이터의 배송 요청사항 */
    protected static final String SEED_DELIVERY_MEMO = "seed-delivery-memo";

    /** 준비 데이터의 회원 번호 */
    protected static final String SEED_MEMBER = "M-0001";

    /** 준비 데이터를 넣는 스레드 이름(= 준비 행의 created_by · updated_by) */
    protected static final String SEED_THREAD = "Test worker";

    protected static final Instant SEED_ORDERED_AT = Instant.parse("2026-12-01T00:00:00Z");

    /** 예외 체인의 맨 안쪽에 오는 pgjdbc 예외. */
    protected static final Class<?> PSQL_EXCEPTION = PSQLException.class;

    @Autowired
    protected TxActors actors;

    @Autowired
    protected SampleOrderService orderService;

    @Autowired
    protected SampleOrderLineService lineService;

    @Autowired
    protected SampleOrderDomainService domainService;

    @Autowired
    protected SampleMemoService memoService;

    @Autowired
    protected SampleOrderRepository orderRepository;

    @Autowired
    protected SampleOrderLineRepository lineRepository;

    @Autowired
    protected SampleMemoRepository memoRepository;

    @BeforeEach
    void cleanTables() {
        actors.inTx(() -> {
            lineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            memoRepository.deleteAllInBatch();
        });
    }

    // --- 준비 ---

    /** 주문 한 건을 넣는다(수령인 = {@link #SEED_RECEIVER}). */
    protected SampleOrderId seedOrder(String orderNo, SampleOrderStatus status) {
        SampleOrderId id = new SampleOrderId(orderNo);
        actors.inTx(() -> orderService.create(orderModel(id, status, SEED_RECEIVER)));
        return id;
    }

    /** 주문 상품을 순번별로 넣는다. */
    protected void seedLines(String orderNo, long... lineNos) {
        actors.inTx(() -> lineService.createAll(Arrays.stream(lineNos).mapToObj(lineNo -> lineModel(orderNo, lineNo)).toList()));
    }

    /** 메모 한 건을 넣고 채번된 id 를 돌려준다. */
    protected Long seedMemo(String title) {
        return actors.callInTx(() -> memoService.create(SampleMemo.builder().ownerNo(SEED_MEMBER).title(title).build()));
    }

    /** 키 · 상태 · 수령인 외에는 준비 값으로 채운 주문 모델. */
    protected static SampleOrder orderModel(SampleOrderId id, SampleOrderStatus status, String receiverName) {
        return SampleOrder.builder()
            .id(id)
            .status(status)
            .orderedAt(SEED_ORDERED_AT)
            .memberNo(SEED_MEMBER)
            .receiverName(receiverName)
            .deliveryMemo(SEED_DELIVERY_MEMO)
            .totalPayAmount(new BigDecimal("2500"))
            .build();
    }

    /** 순번별 준비 상품 모델(단품 = {@code ITEM-<순번>}, 수량 1, 판매가 1000). */
    protected static SampleOrderLine lineModel(String orderNo, long lineNo) {
        return SampleOrderLine.builder()
            .orderNo(orderNo)
            .lineNo(lineNo)
            .itemNo("ITEM-" + lineNo)
            .itemName("item " + lineNo)
            .quantity(1)
            .saleAmount(new BigDecimal("1000"))
            .build();
    }

    // --- 결과 확인 (새 트랜잭션에서 다시 읽는다) ---

    /** 주문 행. 없으면 {@code null}. */
    protected OrderRow orderRow(SampleOrderId id) {
        return actors.callInTx(() -> orderRepository.findById(id.value()).map(OrderRow::of).orElse(null));
    }

    /** 주문 상품 행. 없으면 {@code null}. */
    protected LineRow lineRow(String orderNo, long lineNo) {
        return actors.callInTx(() -> lineRepository.findById(new SampleOrderLineEntityId(orderNo, lineNo)).map(LineRow::of).orElse(null));
    }

    /** 주문에 남은 상품 순번들. */
    protected List<Long> lineNosOf(String orderNo) {
        return actors.callInTx(() -> lineRepository.findAllByIdOrderNoOrderByIdLineNoAsc(orderNo).stream()
            .map(line -> line.getId().getLineNo())
            .toList());
    }

    /** 메모 행 수. */
    protected long memoCount() {
        return actors.callInTx(() -> memoRepository.count());
    }

    /** 스레드 {@code thread} 가 보낸 SQL 중 {@code prefix} 로 시작하는 것(예: {@code "update"}). */
    protected static List<String> sqlOf(String thread, String prefix) {
        return Evidence.sqlOf(thread).stream().filter(sql -> sql.startsWith(prefix)).toList();
    }

    // --- 공통 단언 ---

    /**
     * UPDATE · DELETE 가 0 건 처리돼 난 낙관적 락 예외를 단언한다. {@code @Version} 이 없어도 Hibernate 는 처리 건수가 1 이 아니면 이 예외를 낸다.
     *
     * <p>체인은 배치 크기와 상관없이 같고, 메시지 앞부분만 다르다(배치: {@code Batch update returned unexpected row count from update <배치 내 위치>},
     * 배치 끔: {@code Unexpected row count}).
     *
     * @param batching  JDBC 배치(1000)로 실행됐는가
     * @param sqlPrefix 0 건이 된 문장의 앞부분(예: {@code "update lab_ref.sample_order set"})
     */
    protected static void assertRowCountZero(Throwable thrown, boolean batching, Class<?> entityClass, Object id, String sqlPrefix) {
        assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
            ObjectOptimisticLockingFailureException.class,
            StaleObjectStateException.class,
            StaleStateException.class);
        assertThat(thrown).hasMessageStartingWith(batching
            ? "Batch update returned unexpected row count from update 0 (expected row count 1 but was 0)"
            : "Unexpected row count (expected row count 1 but was 0)");
        assertThat(thrown).hasMessageContaining("[" + sqlPrefix);
        assertThat(thrown).hasMessageEndingWith("for entity [" + entityClass.getName() + " with id '" + id + "']");
        assertThat(ExceptionChain.sqlState(thrown)).as("SQL 오류가 아니라 처리 건수 검사에서 난 예외다").isEmpty();
    }

    /** 다른 트랜잭션이 잠근 행을 NOWAIT 로 잠가 읽다 난 예외를 단언한다. */
    protected static void assertNowaitLockFailure(Throwable thrown) {
        assertThat(thrown).isInstanceOf(PessimisticLockingFailureException.class);
        assertThat(ExceptionChain.typesOf(thrown)).containsExactly(
            CannotAcquireLockException.class,
            LockTimeoutException.class,
            PSQL_EXCEPTION);
        assertThat(thrown).hasMessageContaining("could not obtain lock on row in relation \"sample_order\"");
        assertThat(thrown).hasMessageContaining("for no key update of soe1_0 nowait");
        assertThat(ExceptionChain.sqlState(thrown)).contains("55P03");
    }

    protected record OrderRow(String status, String receiverName, String deliveryMemo, String memberNo,
                              String createdBy, String updatedBy) {

        static OrderRow of(SampleOrderEntity entity) {
            return new OrderRow(entity.getStatusCode(), entity.getReceiverName(), entity.getDeliveryMemo(),
                entity.getMemberNo(), entity.getCreatedBy(), entity.getUpdatedBy());
        }
    }

    protected record LineRow(String itemNo, String itemName, Integer quantity, BigDecimal saleAmount,
                             String createdBy, String updatedBy) {

        static LineRow of(SampleOrderLineEntity entity) {
            return new LineRow(entity.getItemNo(), entity.getItemName(), entity.getQuantity(), entity.getSaleAmount(),
                entity.getCreatedBy(), entity.getUpdatedBy());
        }
    }

}
