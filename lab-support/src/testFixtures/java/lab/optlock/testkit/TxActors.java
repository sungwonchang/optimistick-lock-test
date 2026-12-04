package lab.optlock.testkit;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.concurrent.Callable;

/**
 * {@link TxActor} 를 만드는 곳. 테스트에 {@code @Autowired TxActors actors} 로 주입한다.
 */
public final class TxActors {

    private final PlatformTransactionManager transactionManager;
    private final EntityManager entityManager;
    private final LockProbe lockProbe;

    public TxActors(PlatformTransactionManager transactionManager, EntityManager entityManager, DataSource dataSource) {
        this.transactionManager = transactionManager;
        this.entityManager = entityManager;
        this.lockProbe = new LockProbe(dataSource);
    }

    /** 트랜잭션을 열지 않은 배우. 서비스가 스스로 트랜잭션을 여닫는 호출을 이름 붙은 스레드에서 돌릴 때 쓴다. */
    public TxActor actor(String name) {
        return new TxActor(name, transactionManager, entityManager, lockProbe);
    }

    /** 기본 격리수준(READ COMMITTED)으로 트랜잭션을 연 배우. */
    public TxActor begin(String name) {
        return actor(name).begin();
    }

    /** 격리수준을 정해 트랜잭션을 연 배우. */
    public TxActor begin(String name, Isolation isolation) {
        return actor(name).begin(isolation);
    }

    /**
     * 호출한 스레드에서 새 트랜잭션 하나로 실행하고 커밋한다. 준비 데이터를 넣을 때 쓴다.
     *
     * <p>커넥션의 auto-commit 이 꺼져 있어서 트랜잭션 밖에서 {@code JdbcTemplate} 으로 쓴 내용은 커넥션 반납 때 롤백된다.
     * 준비 · 정리는 반드시 이 메서드(또는 {@code @Transactional} 인 리포지토리 메서드) 안에서 한다.
     */
    public void inTx(ThrowingRunnable work) {
        callInTx(() -> {
            work.run();
            return null;
        });
    }

    /** 호출한 스레드에서 새 트랜잭션 하나로 실행하고 커밋한 뒤 결과를 돌려준다. 결과를 DB 에서 다시 읽을 때 쓴다. */
    public <T> T callInTx(Callable<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> {
            try {
                return work.call();
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
