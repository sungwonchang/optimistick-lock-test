package lab.optlock.refstyle.memo.mapper;

import lab.optlock.refstyle.memo.entity.SampleMemoEntity;
import lab.optlock.refstyle.memo.model.SampleMemo;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/** 메모 엔티티 ↔ 모델 변환기. */
@Mapper
public interface SampleMemoMapper {

    SampleMemo toModel(SampleMemoEntity entity);

    /** 모델의 {@code id} 도 그대로 옮긴다. id 가 채워진 모델을 넘기면 새 엔티티가 아니라 detached 엔티티가 된다. */
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    SampleMemoEntity toEntity(SampleMemo model);

    /** 수정 가능한 컬럼(제목)만 옮긴다. */
    void updateEntity(@MappingTarget SampleMemoEntity entity, SampleMemo model);
}
