package lab.optlock.support.jpa;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectRetrievalFailureException;

/**
 * 리포지토리 공통 조회. {@code JpaRepository} 와 함께 상속한다.
 *
 * <p>참조 프로젝트의 리포지토리 확장과 같은 동작이다: {@link #get} 은 없으면 예외, {@link #getForUpdate} 는 행을 잠가 읽는다.
 */
public interface SelectExtensions<T, ID> {

    /**
     * @throws ObjectRetrievalFailureException 행이 없을 때
     */
    T get(ID id);

    /**
     * 행을 잠가 읽는다. PostgreSQL 에서는 {@code SELECT … FOR NO KEY UPDATE} (+ {@link LockWait} 에 따라 {@code NOWAIT} / {@code SKIP LOCKED}).
     *
     * @throws ObjectRetrievalFailureException    행이 없을 때
     * @throws PessimisticLockingFailureException 잠그지 못했을 때
     */
    T getForUpdate(ID id, LockWait lockWait);

    /**
     * {@code SELECT … FOR NO KEY UPDATE NOWAIT}. 다른 트랜잭션이 잠근 행이면 기다리지 않고 바로 실패한다.
     */
    default T getForUpdate(ID id) {
        return getForUpdate(id, LockWait.NO_WAIT);
    }
}
