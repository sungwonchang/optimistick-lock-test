package lab.optlock.refstyle.order.sampleorderline.service;

import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntityId;
import lab.optlock.refstyle.order.sampleorderline.mapper.SampleOrderLineMapper;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import lab.optlock.refstyle.order.sampleorderline.repository.SampleOrderLineRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 주문 상품 층 서비스. 이 테이블 하나의 CRUD 만 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SampleOrderLineService {

    private final SampleOrderLineRepository repository;
    private final SampleOrderLineMapper mapper;

    public SampleOrderLine get(String orderNo, Long lineNo) {
        return mapper.toModel(repository.get(new SampleOrderLineEntityId(orderNo, lineNo)));
    }

    public Optional<SampleOrderLine> find(String orderNo, Long lineNo) {
        return repository.findById(new SampleOrderLineEntityId(orderNo, lineNo)).map(mapper::toModel);
    }

    /**
     * 주문의 상품 목록 (순번순)
     */
    public List<SampleOrderLine> getAllByOrderNo(String orderNo) {
        return repository.findAllByIdOrderNoOrderByIdLineNoAsc(orderNo).stream()
            .map(mapper::toModel)
            .toList();
    }

    @Transactional
    public SampleOrderLine create(SampleOrderLine model) {
        return mapper.toModel(repository.save(mapper.toEntity(model)));
    }

    @Transactional
    public List<SampleOrderLine> createAll(List<SampleOrderLine> models) {
        return repository.saveAll(models.stream().map(mapper::toEntity).toList()).stream()
            .map(mapper::toModel)
            .toList();
    }

    /**
     * 조회해서 → 수정 가능한 컬럼을 덮어쓴다. 저장은 트랜잭션 종료 시 JPA 변경 감지가 맡는다.
     */
    @Transactional
    public SampleOrderLine update(SampleOrderLine model) {
        var entity = repository.get(new SampleOrderLineEntityId(model.orderNo(), model.lineNo()));
        mapper.updateEntity(entity, model);
        return mapper.toModel(entity);
    }

    @Transactional
    public void delete(String orderNo, Long lineNo) {
        repository.deleteById(new SampleOrderLineEntityId(orderNo, lineNo));
    }

    @Transactional
    public void deleteAllByOrderNo(String orderNo) {
        repository.deleteAllByIdOrderNo(orderNo);
    }
}
