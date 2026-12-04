package lab.optlock.refstyle.variant.dynamicupdate.service;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.variant.dynamicupdate.mapper.SampleOrderDynamicMapper;
import lab.optlock.refstyle.variant.dynamicupdate.repository.SampleOrderDynamicRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>대조군(R9)</b> — {@code @DynamicUpdate} 주문 층 서비스. 기존 {@code SampleOrderService} 의 {@code get} · {@code create} · {@code update} 와 같은 모양이다.
 *
 * <p>들어오고 나가는 것은 기존 주문 모델 {@link SampleOrder} 다. 엔티티는 층 밖으로 나가지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SampleOrderDynamicService {

    private final SampleOrderDynamicRepository repository;
    private final SampleOrderDynamicMapper mapper;

    public SampleOrder get(SampleOrderId orderId) {
        return mapper.toModel(repository.get(orderId.value()));
    }

    /**
     * 저장한다. 키를 호출하는 쪽이 채우므로 {@code save} 는 merge 로 동작한다(먼저 SELECT, 없으면 INSERT · 있으면 UPDATE).
     */
    @Transactional
    public SampleOrder create(SampleOrder model) {
        return mapper.toModel(repository.save(mapper.toEntity(model)));
    }

    /**
     * 조회해서 → 수정 가능한 컬럼을 덮어쓴다. 저장은 트랜잭션 종료 시 변경 감지가 맡고, {@code @DynamicUpdate} 라 바뀐 컬럼만 SET 한다.
     */
    @Transactional
    public SampleOrder update(SampleOrder model) {
        var entity = repository.get(model.getId().value());
        mapper.updateEntity(entity, model);
        return mapper.toModel(entity);
    }
}
