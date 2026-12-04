package lab.optlock.classic.repository;

import lab.optlock.classic.entity.AssignedIdOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignedIdOrderRepository extends JpaRepository<AssignedIdOrder, Long> {
}
