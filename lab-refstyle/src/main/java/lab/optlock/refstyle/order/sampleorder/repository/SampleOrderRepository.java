package lab.optlock.refstyle.order.sampleorder.repository;

import lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity;
import lab.optlock.support.jpa.SelectExtensions;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 주문 마스터 Repository. */
@Repository
public interface SampleOrderRepository
    extends JpaRepository<SampleOrderEntity, String>, SelectExtensions<SampleOrderEntity, String> {

    List<SampleOrderEntity> findAllByMemberNoOrderByOrderedAtDesc(String memberNo);
}
