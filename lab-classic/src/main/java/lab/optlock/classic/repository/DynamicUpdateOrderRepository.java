package lab.optlock.classic.repository;

import lab.optlock.classic.entity.DynamicUpdateOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DynamicUpdateOrderRepository extends JpaRepository<DynamicUpdateOrder, Long> {
}
