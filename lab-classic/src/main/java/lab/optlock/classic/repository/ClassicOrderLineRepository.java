package lab.optlock.classic.repository;

import lab.optlock.classic.entity.ClassicOrderLine;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClassicOrderLineRepository extends JpaRepository<ClassicOrderLine, Long> {
}
