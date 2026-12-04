package lab.optlock.support.jpa;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.support.JpaEntityInformation;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.orm.ObjectRetrievalFailureException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

/**
 * {@link SelectExtensions} 를 모든 리포지토리에 붙이는 베이스 클래스.
 *
 * <p>{@code @EnableJpaRepositories(repositoryBaseClass = LabJpaRepository.class)} 로 켠다.
 * {@code save} · {@code delete} 같은 나머지 동작은 Spring Data JPA 의 {@link SimpleJpaRepository} 그대로다.
 */
public class LabJpaRepository<T, ID> extends SimpleJpaRepository<T, ID> implements SelectExtensions<T, ID> {

    private final EntityManager em;
    private final Class<T> domainClass;

    public LabJpaRepository(JpaEntityInformation<T, ?> entityInformation, EntityManager entityManager) {
        super(entityInformation, entityManager);
        this.em = entityManager;
        this.domainClass = entityInformation.getJavaType();
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ObjectRetrievalFailureException.class)
    public T get(ID id) {
        Assert.notNull(id, "The given id must not be null");

        T entity = em.find(domainClass, id);
        if (entity == null) {
            throw new ObjectRetrievalFailureException(domainClass, id);
        }
        return entity;
    }

    @Override
    @Transactional(noRollbackFor = ObjectRetrievalFailureException.class)
    public T getForUpdate(ID id, LockWait lockWait) {
        Assert.notNull(id, "The given id must not be null");
        Assert.notNull(lockWait, "lockWait must not be null");

        T entity = em.find(domainClass, id, LockModeType.PESSIMISTIC_WRITE, lockWait.toHints());
        if (entity == null) {
            throw new ObjectRetrievalFailureException(domainClass, id);
        }
        return entity;
    }
}
