package lab.optlock.refstyle.variant.dynamicupdate.mapper;

import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import lab.optlock.refstyle.variant.dynamicupdate.entity.SampleOrderDynamicEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * <b>대조군(R9)</b> — {@link SampleOrderDynamicEntity} ↔ 기존 주문 모델 {@link SampleOrder} 변환기.
 * 기존 {@code SampleOrderMapper} 와 같은 모양이다.
 */
@Mapper
public interface SampleOrderDynamicMapper {

    @Mapping(target = "id.value", source = "orderNo")
    @Mapping(target = "status", source = "statusCode")
    @Mapping(target = "lines", ignore = true)
    SampleOrder toModel(SampleOrderDynamicEntity entity);

    @Mapping(target = "orderNo", source = "id.value")
    @Mapping(target = "statusCode", source = "status")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    SampleOrderDynamicEntity toEntity(SampleOrder model);

    /**
     * 수정 가능한 컬럼(setter 가 있는 것)을 <b>전부</b> 모델 값으로 덮어쓴다 — 기존 주문 매퍼와 같다.
     *
     * <p>모델이 오래된 값을 들고 있으면 그 값도 덮어쓰므로, 엔티티가 그사이 바뀐 행을 읽었다면 변경 감지는 그 컬럼도 "바뀌었다"고 본다.
     */
    @Mapping(target = "statusCode", source = "status")
    void updateEntity(@MappingTarget SampleOrderDynamicEntity entity, SampleOrder model);
}
