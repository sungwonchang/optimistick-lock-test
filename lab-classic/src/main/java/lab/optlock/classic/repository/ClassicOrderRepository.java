package lab.optlock.classic.repository;

import lab.optlock.classic.entity.ClassicOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ClassicOrderRepository extends JpaRepository<ClassicOrder, Long> {

    @Query("select distinct o from ClassicOrder o left join fetch o.lines where o.id = :id")
    Optional<ClassicOrder> findWithLinesById(@Param("id") Long id);
}
