package lab.optlock.classic.repository;

import lab.optlock.classic.entity.AllLockOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AllLockOrderRepository extends JpaRepository<AllLockOrder, Long> {
}
