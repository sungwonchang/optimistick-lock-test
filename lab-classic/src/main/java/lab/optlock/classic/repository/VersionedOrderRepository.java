package lab.optlock.classic.repository;

import lab.optlock.classic.entity.VersionedOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VersionedOrderRepository extends JpaRepository<VersionedOrder, Long> {
}
