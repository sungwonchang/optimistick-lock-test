package lab.optlock.testkit;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * {@link TxActor} 가 시작해 놓은 단계. 잠금 대기처럼 바로 끝나지 않는 단계를 다룰 때 쓴다.
 *
 * <pre>{@code
 * PendingStep<Void> flush = tx2.startFlush();   // tx1 이 잡은 행을 UPDATE → 대기
 * flush.awaitBlockedBy(tx1);                    // 정말 tx1 때문에 기다리는지 DB 에 확인
 * tx1.commit();                                 // 잠금 해제
 * flush.await();                                // tx2 의 UPDATE 가 끝난다(예외가 났으면 여기서 던져진다)
 * }</pre>
 */
public final class PendingStep<T> {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(20);

    private final TxActor actor;
    private final LockProbe lockProbe;
    private final Future<T> future;

    PendingStep(TxActor actor, LockProbe lockProbe, Future<T> future) {
        this.actor = actor;
        this.lockProbe = lockProbe;
        this.future = future;
    }

    public boolean isDone() {
        return future.isDone();
    }

    /**
     * 단계가 끝나기를 기다려 결과를 돌려준다. 단계가 던진 예외는 감싸지 않고 그대로 다시 던진다.
     *
     * @throws AssertionError 제한 시간 안에 끝나지 않았을 때
     */
    public T await() {
        try {
            return future.get(TxActor.STEP_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw sneakyThrow(e.getCause());
        } catch (TimeoutException e) {
            throw new AssertionError("%s: 단계가 %s 안에 끝나지 않았다. backend: %s"
                .formatted(actor.name(), TxActor.STEP_TIMEOUT, lockProbe.describe(actor.backendPid())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(actor.name() + ": 기다리는 중 인터럽트됐다", e);
        }
    }

    /**
     * 단계가 예외로 끝나기를 기다려 그 예외를 돌려준다. cause 체인과 스택트레이스를 증거에 남긴다.
     *
     * @throws AssertionError 예외 없이 끝났을 때
     */
    public Throwable awaitFailure(String label) {
        return Evidence.capture(label, this::await);
    }

    /**
     * 이 단계가 {@code blocker} 가 쥔 잠금을 기다리는 상태가 될 때까지 기다린다.
     *
     * <p>이 배우가 {@link TxActor#begin} 으로 트랜잭션을 열어 둔 경우에는 바로 그 백엔드가 기다리는지 확인하고,
     * 서비스가 스스로 연 트랜잭션처럼 백엔드를 모르는 경우에는 "{@code blocker} 때문에 기다리는 백엔드가 있는지"를 확인한다.
     *
     * @throws AssertionError 기다리지 않고 끝났거나 제한 시간 안에 대기 상태가 되지 않았을 때
     */
    public PendingStep<T> awaitBlockedBy(TxActor blocker) {
        int blockerPid = blocker.backendPid();
        if (blockerPid < 0) {
            throw new IllegalStateException(blocker.name() + ": begin() 으로 연 트랜잭션이 없어 백엔드를 알 수 없다");
        }
        long deadline = System.nanoTime() + TxActor.STEP_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            List<Integer> blocked = lockProbe.pidsBlockedBy(blockerPid);
            int ownPid = actor.backendPid();
            boolean waiting = ownPid >= 0 ? blocked.contains(ownPid) : !blocked.isEmpty();
            if (waiting) {
                Evidence.note("%s 가 %s(backend %d)의 잠금 해제를 기다리는 중 — pg_blocking_pids 로 확인 (대기 중인 backend: %s)",
                    actor.name(), blocker.name(), blockerPid, blocked);
                return this;
            }
            if (future.isDone()) {
                throw new AssertionError("%s: %s 의 잠금을 기다릴 줄 알았는데 기다리지 않고 끝났다"
                    .formatted(actor.name(), blocker.name()));
            }
            sleep();
        }
        throw new AssertionError("%s: %s 안에 잠금 대기 상태가 되지 않았다. backend: %s"
            .formatted(actor.name(), TxActor.STEP_TIMEOUT, lockProbe.describe(actor.backendPid())));
    }

    /**
     * 이 단계가 (누구 때문이든) 잠금을 기다리는 상태가 될 때까지 기다린다.
     * 이 배우가 {@link TxActor#begin} 으로 트랜잭션을 열어 둔 경우에만 쓸 수 있다.
     */
    public PendingStep<T> awaitBlockedOnLock() {
        int ownPid = actor.backendPid();
        if (ownPid < 0) {
            throw new IllegalStateException(actor.name()
                + ": begin() 으로 연 트랜잭션이 없어 백엔드를 알 수 없다. awaitBlockedBy(blocker) 를 쓴다");
        }
        long deadline = System.nanoTime() + TxActor.STEP_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (lockProbe.isWaitingOnLock(ownPid)) {
                Evidence.note("%s(backend %d)가 잠금을 기다리는 중 — 막고 있는 backend: %s",
                    actor.name(), ownPid, lockProbe.blockersOf(ownPid));
                return this;
            }
            if (future.isDone()) {
                throw new AssertionError(actor.name() + ": 잠금을 기다릴 줄 알았는데 기다리지 않고 끝났다");
            }
            sleep();
        }
        throw new AssertionError("%s: %s 안에 잠금 대기 상태가 되지 않았다. backend: %s"
            .formatted(actor.name(), TxActor.STEP_TIMEOUT, lockProbe.describe(ownPid)));
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL_INTERVAL.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("잠금 대기를 확인하는 중 인터럽트됐다", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable throwable) throws E {
        throw (E) throwable;
    }
}
