package lab.optlock.refstyle.order.sampleorder.mapper;

import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.refstyle.order.sampleorder.model.SampleOrder;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/**
 * 주문 엔티티 ↔ 모델 변환기. 이 테이블만 변환한다(주문 상품 목록은 비워 둔다).
 */
@Mapper
public interface SampleOrderMapper {

    @Mapping(target = "id.value", source = "orderNo")
    @Mapping(target = "status", source = "statusCode")
    @Mapping(target = "lines", ignore = true)
    SampleOrder toModel(SampleOrderEntity entity);

    @Mapping(target = "orderNo", source = "id.value")
    @Mapping(target = "statusCode", source = "status")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    SampleOrderEntity toEntity(SampleOrder model);

    /**
     * 수정 가능한 컬럼(setter 가 있는 것)을 <b>전부</b> 모델 값으로 덮어쓴다. 키, 회원, 주문일시는 바뀌지 않는다.
     *
     * <p>모델이 오래된 값(다른 트랜잭션이 바꾸기 전에 읽은 값)을 들고 있으면 그 값도 그대로 덮어쓴다.
     */
    @Mapping(target = "statusCode", source = "status")
    void updateEntity(@MappingTarget SampleOrderEntity entity, SampleOrder model);
}
