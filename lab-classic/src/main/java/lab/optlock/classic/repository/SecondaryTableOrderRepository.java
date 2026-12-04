package lab.optlock.classic.repository;

import lab.optlock.classic.entity.SecondaryTableOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SecondaryTableOrderRepository extends JpaRepository<SecondaryTableOrder, Long> {
}
