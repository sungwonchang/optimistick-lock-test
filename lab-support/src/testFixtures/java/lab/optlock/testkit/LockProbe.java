package lab.optlock.testkit;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;

/**
 * PostgreSQL 에게 "저 백엔드가 지금 잠금을 기다리는가"를 묻는다.
 *
 * <p>잠금 대기를 sleep 으로 어림하지 않고 {@code pg_stat_activity} · {@code pg_blocking_pids()} 로 확인하므로
 * "tx2 의 UPDATE 가 tx1 의 커밋을 기다렸다"를 테스트가 결정적으로 단언할 수 있다.
 * 조회는 풀에서 꺼낸 별도 커넥션으로 한다(각본의 트랜잭션과 무관).
 */
final class LockProbe {

    private final JdbcTemplate jdbc;

    LockProbe(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    /** {@code pid} 백엔드가 잠금을 기다리는 중인가. */
    boolean isWaitingOnLock(int pid) {
        Boolean waiting = jdbc.queryForObject(
            "select coalesce((select wait_event_type = 'Lock' from pg_stat_activity where pid = ?), false)",
            Boolean.class, pid);
        return Boolean.TRUE.equals(waiting);
    }

    /** {@code blockerPid} 때문에 잠금을 기다리는 백엔드들. */
    List<Integer> pidsBlockedBy(int blockerPid) {
        return jdbc.queryForList(
            "select a.pid from pg_stat_activity a"
                + " where a.wait_event_type = 'Lock' and ? = any(pg_blocking_pids(a.pid))",
            Integer.class, blockerPid);
    }

    /** {@code pid} 백엔드를 막고 있는 백엔드들. */
    List<Integer> blockersOf(int pid) {
        return jdbc.queryForList("select unnest(pg_blocking_pids(?))", Integer.class, pid);
    }

    /** 진단용: {@code pid} 백엔드의 상태와 마지막 쿼리. */
    String describe(int pid) {
        if (pid < 0) {
            return "(backend pid unknown)";
        }
        List<String> rows = jdbc.query(
            "select 'state=' || coalesce(state, '?') || ', wait_event_type=' || coalesce(wait_event_type, '-')"
                + " || ', wait_event=' || coalesce(wait_event, '-') || ', query=' || coalesce(query, '')"
                + " from pg_stat_activity where pid = ?",
            (resultSet, rowNum) -> resultSet.getString(1), pid);
        return rows.isEmpty() ? "(backend " + pid + " is gone)" : rows.getFirst();
    }
}
