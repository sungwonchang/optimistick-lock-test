package lab.optlock.refstyle.order.sampleorderline.repository;

import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntity;
import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntityId;
import lab.optlock.support.jpa.SelectExtensions;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 주문 상품 Repository. 복합키 필드는 {@code Id} 접두어로 닿는다({@code id.orderNo}).
 */
@Repository
public interface SampleOrderLineRepository
    extends JpaRepository<SampleOrderLineEntity, SampleOrderLineEntityId>,
    SelectExtensions<SampleOrderLineEntity, SampleOrderLineEntityId> {

    List<SampleOrderLineEntity> findAllByIdOrderNoOrderByIdLineNoAsc(String orderNo);

    /**
     * 파생 삭제 쿼리. Spring Data JPA 는 대상 행을 먼저 SELECT 한 뒤 엔티티마다 {@code remove} 하므로
     * {@code DELETE … WHERE (order_no, line_no) = …} 가 행 수만큼 나간다(한 문장으로 지우는 벌크 삭제가 아니다).
     */
    void deleteAllByIdOrderNo(String orderNo);
}
