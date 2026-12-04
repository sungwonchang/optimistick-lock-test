package lab.optlock.refstyle.order.sampleorder.service;

import lab.optlock.refstyle.order.sampleorder.mapper.SampleOrderMapper;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.order.sampleorder.model.vo.SampleOrderId;
import lab.optlock.refstyle.order.sampleorder.repository.SampleOrderRepository;
import lab.optlock.support.jpa.LockWait;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 주문 마스터 층 서비스. 이 테이블 하나의 CRUD 만 한다(규칙·잠금 순서는 도메인 서비스가 갖는다).
 *
 * <p>들어오고 나가는 것은 모델이다. 엔티티는 층 밖으로 나가지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SampleOrderService {

    private final SampleOrderRepository repository;
    private final SampleOrderMapper mapper;

    public SampleOrder get(SampleOrderId orderId) {
        return mapper.toModel(repository.get(orderId.value()));
    }

    public Optional<SampleOrder> find(SampleOrderId orderId) {
        return repository.findById(orderId.value()).map(mapper::toModel);
    }

    /**
     * 행을 잠가서 조회한다(NOWAIT). 같은 트랜잭션에서 이어서 {@link #update} 할 때 쓴다.
     */
    @Transactional
    public SampleOrder getForUpdate(SampleOrderId orderId) {
        return mapper.toModel(repository.getForUpdate(orderId.value()));
    }

    /**
     * 행을 잠가서 조회하되 잠금을 기다리는 방식을 고른다. {@link LockWait#WAIT} 이면 다른 트랜잭션이 잠금을 풀 때까지 기다린다.
     */
    @Transactional
    public SampleOrder getForUpdate(SampleOrderId orderId, LockWait lockWait) {
        return mapper.toModel(repository.getForUpdate(orderId.value(), lockWait));
    }

    public List<SampleOrder> getAllByMember(String memberNo) {
        return repository.findAllByMemberNoOrderByOrderedAtDesc(memberNo).stream()
            .map(mapper::toModel)
            .toList();
    }

    /**
     * 저장한다. 키를 호출하는 쪽이 채우므로 {@code save} 는 merge 로 동작한다(먼저 SELECT, 없으면 INSERT · 있으면 UPDATE).
     */
    @Transactional
    public SampleOrder create(SampleOrder model) {
        return mapper.toModel(repository.save(mapper.toEntity(model)));
    }

    /**
     * 조회해서 → 수정 가능한 컬럼을 덮어쓴다. 저장은 트랜잭션 종료 시 JPA 변경 감지가 맡는다.
     */
    @Transactional
    public SampleOrder update(SampleOrder model) {
        var entity = repository.get(model.getId().value());
        mapper.updateEntity(entity, model);
        return mapper.toModel(entity);
    }

    @Transactional
    public void delete(SampleOrderId orderId) {
        repository.deleteById(orderId.value());
    }
}
