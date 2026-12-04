package lab.optlock.refstyle.memo.model;

import lombok.Builder;

import java.time.Instant;

/** 메모 모델. 불변이고 JPA 를 모른다. */
@Builder(toBuilder = true)
public record SampleMemo(
    Long id,
    String ownerNo,
    String title,
    Instant updatedAt,
    String updatedBy
) {
}
