package lab.optlock.refstyle.variant.dynamicupdate.repository;

import lab.optlock.refstyle.variant.dynamicupdate.entity.SampleOrderDynamicEntity;
import lab.optlock.support.jpa.SelectExtensions;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** <b>대조군(R9)</b> — {@link SampleOrderDynamicEntity} Repository. 기존 주문 Repository 와 같은 모양이다. */
@Repository
public interface SampleOrderDynamicRepository
    extends JpaRepository<SampleOrderDynamicEntity, String>, SelectExtensions<SampleOrderDynamicEntity, String> {
}
