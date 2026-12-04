package lab.optlock.refstyle.order.sampleorderline.mapper;

import lab.optlock.refstyle.order.sampleorderline.entity.SampleOrderLineEntity;
import lab.optlock.refstyle.order.sampleorderline.model.SampleOrderLine;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * 주문 상품 엔티티 ↔ 모델 변환기. 복합키는 엔티티의 {@code id} 와 모델의 평평한 키 필드 사이를 오간다.
 */
@Mapper
public interface SampleOrderLineMapper {

    @Mapping(target = "orderNo", source = "id.orderNo")
    @Mapping(target = "lineNo", source = "id.lineNo")
    SampleOrderLine toModel(SampleOrderLineEntity entity);

    @Mapping(target = "id.orderNo", source = "orderNo")
    @Mapping(target = "id.lineNo", source = "lineNo")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    SampleOrderLineEntity toEntity(SampleOrderLine model);

    /**
     * 수정 가능한 컬럼(수량, 판매가)만 옮긴다. 키와 상품 정보는 바뀌지 않는다.
     */
    void updateEntity(@MappingTarget SampleOrderLineEntity entity, SampleOrderLine model);
}
