package lab.optlock.support.selftest;

import lab.optlock.support.jpa.SelectExtensions;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProbeRepository extends JpaRepository<ProbeEntity, Long>, SelectExtensions<ProbeEntity, Long> {
}
