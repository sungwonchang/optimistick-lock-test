package lab.optlock.support.jpa;

import org.hibernate.Timeouts;
import org.hibernate.jpa.SpecHints;

import java.util.Map;

/**
 * 비관적 잠금 조회가 잠금을 기다리는 방식.
 * <a href="https://www.postgresql.org/docs/17/sql-select.html#SQL-FOR-UPDATE-SHARE">PostgreSQL locking clause</a>
 */
public enum LockWait {

    /** 잠그지 못한 행은 건너뛴다 ({@code SKIP LOCKED}) */
    SKIP_LOCKED(Timeouts.SKIP_LOCKED_MILLI),

    /** 바로 잠그지 못하면 기다리지 않고 오류를 낸다 ({@code NOWAIT}) */
    NO_WAIT(Timeouts.NO_WAIT_MILLI),

    /** 잠금이 풀릴 때까지 기다린다. DB 의 {@code lock_timeout} · {@code statement_timeout} 을 따른다 */
    WAIT(Timeouts.WAIT_FOREVER_MILLI);

    private final int timeoutMillis;

    LockWait(int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    public Map<String, Object> toHints() {
        return Map.of(SpecHints.HINT_SPEC_LOCK_TIMEOUT, timeoutMillis);
    }
}
