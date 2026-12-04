package lab.optlock.classic.repository;

import lab.optlock.classic.entity.DirtyLockOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DirtyLockOrderRepository extends JpaRepository<DirtyLockOrder, Long> {
}
