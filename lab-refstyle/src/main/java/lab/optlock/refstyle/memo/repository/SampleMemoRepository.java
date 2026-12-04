package lab.optlock.refstyle.memo.repository;

import lab.optlock.refstyle.memo.entity.SampleMemoEntity;
import lab.optlock.support.jpa.SelectExtensions;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** 메모 Repository. */
@Repository
public interface SampleMemoRepository
    extends JpaRepository<SampleMemoEntity, Long>, SelectExtensions<SampleMemoEntity, Long> {
}
