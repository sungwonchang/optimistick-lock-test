package lab.optlock.testkit;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.postgresql.PGConnection;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 트랜잭션 하나를 맡는 배우. 전용 스레드 하나에서만 일하고, 테스트 스레드가 단계 순서(각본)를 정한다.
 *
 * <p>스프링의 트랜잭션은 스레드에 묶인다. 그래서 배우마다 스레드를 따로 두면 한 테스트 안에서 진짜 트랜잭션 둘을
 * 원하는 순서로 엇갈리게 할 수 있다. ({@code @Transactional} 테스트 메서드로는 트랜잭션이 하나뿐이라 재현되지 않는다)
 *
 * <pre>{@code
 * try (TxActor tx1 = actors.begin("tx1"); TxActor tx2 = actors.begin("tx2")) {
 *     Item mine = tx2.call(() -> repository.findById(id).orElseThrow());  // tx2 가 먼저 읽는다
 *     tx1.run(() -> repository.deleteById(id));                            // tx1 이 지우고
 *     tx1.commit();                                                        // 커밋
 *     tx2.run(() -> mine.setName("changed"));                              // tx2 가 읽어 둔 엔티티를 고치고
 *     Throwable thrown = Evidence.capture("tx2 커밋", tx2::commit);         // 커밋(변경 감지 flush)에서 예외
 * }
 * }</pre>
 *
 * <ul>
 *   <li>{@link #begin()} 으로 연 트랜잭션 안에서 부른 리포지토리 · {@code @Transactional} 서비스는 그 트랜잭션에 참여한다(REQUIRED).
 *       flush 와 커밋 시점은 각본이 정한다.</li>
 *   <li>{@link #begin()} 없이 {@link #run} · {@link #call} 로 서비스를 부르면 서비스가 스스로 트랜잭션을 열고 닫는다.
 *       이름 붙은 스레드에서 실제 호출 그대로 돌리고 싶을 때 쓴다.</li>
 *   <li>스레드 이름이 배우 이름이다. 증거 로그의 {@code [tx1]} 표시와 감사 컬럼({@code updated_by})에 그대로 찍힌다.</li>
 * </ul>
 *
 * <p>{@link #close()} 는 열려 있는 트랜잭션을 롤백한다. try-with-resources 로 쓴다.
 */
public final class TxActor implements AutoCloseable {

    /** 한 단계를 기다리는 최대 시간. 넘으면 테스트가 멈춘 것으로 보고 실패시킨다. */
    static final Duration STEP_TIMEOUT = Duration.ofSeconds(30);

    private final String name;
    private final PlatformTransactionManager transactionManager;
    private final EntityManager entityManager;
    private final LockProbe lockProbe;
    private final ExecutorService thread;

    // 아래 둘은 배우 스레드에서만 바꾼다.
    private volatile TransactionStatus status;
    private volatile int backendPid = -1;

    TxActor(String name, PlatformTransactionManager transactionManager, EntityManager entityManager, LockProbe lockProbe) {
        this.name = name;
        this.transactionManager = transactionManager;
        this.entityManager = entityManager;
        this.lockProbe = lockProbe;
        this.thread = Executors.newSingleThreadExecutor(runnable -> {
            Thread created = new Thread(runnable, name);
            created.setDaemon(true);
            return created;
        });
    }

    public String name() {
        return name;
    }

    // --- 트랜잭션 경계 ---

    /** DB 기본 격리수준(PostgreSQL 은 READ COMMITTED)으로 트랜잭션을 연다. */
    public TxActor begin() {
        return begin(Isolation.DEFAULT);
    }

    /**
     * 격리수준을 정해 트랜잭션을 연다.
     *
     * <p>REPEATABLE READ · SERIALIZABLE 의 스냅샷은 여는 순간이 아니라 이 트랜잭션의 첫 쿼리에서 잡힌다(PostgreSQL).
     */
    public TxActor begin(Isolation isolation) {
        run(() -> {
            if (status != null) {
                throw new IllegalStateException(name + ": 이미 트랜잭션이 열려 있다");
            }
            DefaultTransactionDefinition definition = new DefaultTransactionDefinition();
            definition.setName(name);
            definition.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            definition.setIsolationLevel(isolation.value());
            status = transactionManager.getTransaction(definition);
            // 쿼리를 보내지 않고 드라이버가 접속 때 받아 둔 값을 읽는다(스냅샷에 영향을 주지 않는다).
            backendPid = entityManager.unwrap(Session.class)
                .doReturningWork(connection -> connection.unwrap(PGConnection.class).getBackendPID());
            Evidence.note("BEGIN (isolation=%s, backend pid=%d)", isolation, backendPid);
        });
        return this;
    }

    /**
     * 커밋한다. 변경 감지(dirty checking)로 쌓인 UPDATE/DELETE 가 이때 나가므로, 처리 건수 0 예외도 여기서 난다.
     * 예외는 스프링이 변환한 그대로({@code DataAccessException} 계열) 던져진다.
     */
    public void commit() {
        startCommit().await();
    }

    /** 커밋을 시작만 한다. 커밋의 flush 가 다른 트랜잭션의 잠금을 기다릴 때 쓴다. */
    public PendingStep<Void> startCommit() {
        return startRun(() -> {
            TransactionStatus current = requireActive("commit");
            status = null;
            Evidence.note("COMMIT 시작");
            try {
                transactionManager.commit(current);
            } finally {
                // 커밋의 flush 가 잠금을 기다리는 동안에도 백엔드를 알 수 있게, 끝난 뒤에 지운다.
                backendPid = -1;
            }
            Evidence.note("COMMIT 완료");
        });
    }

    public void rollback() {
        run(() -> {
            TransactionStatus current = requireActive("rollback");
            status = null;
            try {
                transactionManager.rollback(current);
            } finally {
                backendPid = -1;
            }
            Evidence.note("ROLLBACK 완료");
        });
    }

    /**
     * 커밋하지 않고 지금까지의 변경을 SQL 로 내보낸다({@code EntityManager.flush()}).
     *
     * <p>{@code EntityManager} 를 직접 부르므로 여기서 난 예외는 스프링 변환을 거치지 않는다
     * (예: 처리 건수 0 이면 JPA {@code OptimisticLockException}). 앱이 보는 스프링 예외를 확인하려면
     * {@link #commit()} 이나 리포지토리의 {@code flush()} · {@code saveAndFlush()} 를 쓴다.
     */
    public void flush() {
        startFlush().await();
    }

    /** flush 를 시작만 한다. UPDATE/DELETE 가 다른 트랜잭션의 잠금을 기다릴 때 쓴다. */
    public PendingStep<Void> startFlush() {
        return startRun(() -> {
            requireActive("flush");
            entityManager.flush();
        });
    }

    public boolean isActive() {
        return status != null;
    }

    /** {@link #begin} 으로 연 트랜잭션이 쓰는 PostgreSQL 백엔드 pid. 열린 트랜잭션이 없으면 -1. */
    public int backendPid() {
        return backendPid;
    }

    // --- 단계 실행 ---

    /** 배우 스레드에서 실행하고 끝날 때까지 기다린다. 던져진 예외는 그대로 다시 던진다. */
    public void run(ThrowingRunnable step) {
        startRun(step).await();
    }

    /** 배우 스레드에서 실행하고 결과를 돌려준다. 던져진 예외는 그대로 다시 던진다. */
    public <T> T call(Callable<T> step) {
        return start(step).await();
    }

    /** 배우 스레드에서 실행을 시작만 한다. 잠금을 기다릴 수 있는 단계에 쓴다. */
    public PendingStep<Void> startRun(ThrowingRunnable step) {
        return start(() -> {
            step.run();
            return null;
        });
    }

    /** 배우 스레드에서 실행을 시작만 한다. 잠금을 기다릴 수 있는 단계에 쓴다. */
    public <T> PendingStep<T> start(Callable<T> step) {
        Future<T> future = thread.submit(step);
        return new PendingStep<>(this, lockProbe, future);
    }

    /**
     * 열려 있는 트랜잭션을 롤백하고 스레드를 정리한다.
     *
     * <p>배우가 아직 잠금을 기다리는 중이면 롤백은 그 단계 뒤에 예약만 해 둔다. 막고 있던 쪽이 닫히면 이어서 실행된다.
     */
    @Override
    public void close() {
        Future<?> cleanup = thread.submit(() -> {
            TransactionStatus current = status;
            status = null;
            backendPid = -1;
            if (current != null && !current.isCompleted()) {
                transactionManager.rollback(current);
            }
        });
        thread.shutdown();
        try {
            cleanup.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 정리 중 오류와 대기 시간 초과는 테스트 결과에 영향을 주지 않게 넘긴다.
        }
    }

    private TransactionStatus requireActive(String action) {
        TransactionStatus current = status;
        if (current == null) {
            throw new IllegalStateException(name + ": 열린 트랜잭션이 없어 " + action + " 할 수 없다");
        }
        return current;
    }
}
