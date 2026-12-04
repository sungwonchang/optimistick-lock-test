package lab.optlock.refstyle;

import lab.optlock.refstyle.memo.model.SampleMemo;
import lab.optlock.refstyle.memo.repository.SampleMemoRepository;
import lab.optlock.refstyle.memo.service.SampleMemoService;
import lab.optlock.refstyle.order.business.service.SampleOrderDomainService;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrderStatus;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorder.repository.SampleOrderRepository;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.refstyle.order.sampleorderline.repository.SampleOrderLineRepository;
import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 참조 방식 층(entity · model · mapper · repository · service)이 한 바퀴 도는지 확인한다.
 */
@LabTest
class RefstyleSmokeTest {

    @Autowired
    TxActors actors;

    @Autowired
    SampleOrderDomainService orderDomainService;

    @Autowired
    SampleMemoService memoService;

    @Autowired
    SampleOrderRepository orderRepository;

    @Autowired
    SampleOrderLineRepository lineRepository;

    @Autowired
    SampleMemoRepository memoRepository;

    @BeforeEach
    void clean() {
        actors.inTx(() -> {
            lineRepository.deleteAllInBatch();
            orderRepository.deleteAllInBatch();
            memoRepository.deleteAllInBatch();
        });
    }

    @Test
    @DisplayName("주문을 만들고 → 잠가 읽어 수령인을 바꾸고 → 조립해 읽는다")
    void orderRoundTrip() {
        SampleOrderId orderId = new SampleOrderId("SMOKE-0001");

        orderDomainService.place(orderId, "M-0001", "receiver-a", List.of(
            SampleOrderLine.builder().itemNo("ITEM-1").itemName("item one").quantity(2).saleAmount(new BigDecimal("1000")).build(),
            SampleOrderLine.builder().itemNo("ITEM-2").itemName("item two").quantity(1).saleAmount(new BigDecimal("500")).build()));
        orderDomainService.changeReceiver(orderId, "receiver-b");

        SampleOrder loaded = orderDomainService.get(orderId);

        assertThat(loaded.getStatus()).isEqualTo(SampleOrderStatus.ORDERED);
        assertThat(loaded.getReceiverName()).isEqualTo("receiver-b");
        assertThat(loaded.getTotalPayAmount()).isEqualByComparingTo("2500");
        assertThat(loaded.getLines()).extracting(SampleOrderLine::lineNo).containsExactly(1L, 2L);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedBy()).isNotBlank();
    }

    @Test
    @DisplayName("생성형 키 메모를 만들고 → 수정하고 → 읽는다")
    void memoRoundTrip() {
        Long id = memoService.create(SampleMemo.builder().ownerNo("M-0001").title("first").build());

        memoService.update(memoService.get(id).toBuilder().title("second").build());

        assertThat(memoService.get(id).title()).isEqualTo("second");
    }
}
