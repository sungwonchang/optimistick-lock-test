package lab.optlock.refstyle.memo.service;

import lab.optlock.refstyle.memo.mapper.SampleMemoMapper;
import lab.optlock.refstyle.memo.model.SampleMemo;
import lab.optlock.refstyle.memo.repository.SampleMemoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메모 서비스 — 참조 프로젝트의 옛 모양(생성형 키, 수정할 때 {@code save} 를 한 번 더 부른다).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SampleMemoService {

    private final SampleMemoRepository repository;
    private final SampleMemoMapper mapper;

    public SampleMemo get(long id) {
        return mapper.toModel(repository.get(id));
    }

    /**
     * 저장하고 키를 돌려준다. 모델의 id 가 비어 있으면 persist(INSERT), 채워져 있으면 {@code save} 가 merge 로 동작한다.
     */
    @Transactional
    public Long create(SampleMemo model) {
        var entity = mapper.toEntity(model);
        return repository.save(entity).getId();
    }

    /**
     * 조회해서 → 수정 가능한 컬럼을 덮어쓰고 → {@code save} 를 부른다(이미 영속 상태라 merge 는 같은 인스턴스를 돌려준다).
     * UPDATE 는 트랜잭션 종료 시 변경 감지가 보낸다.
     */
    @Transactional
    public SampleMemo update(SampleMemo model) {
        var entity = repository.get(model.id());

        mapper.updateEntity(entity, model);

        entity = repository.save(entity);

        return mapper.toModel(entity);
    }

    @Transactional
    public void delete(long id) {
        repository.deleteById(id);
    }
}
