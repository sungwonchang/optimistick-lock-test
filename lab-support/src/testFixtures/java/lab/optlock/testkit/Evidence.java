package lab.optlock.testkit;

import java.util.List;

/**
 * 테스트가 증거 파일({@code evidence/<모듈>/<테스트 클래스>/<테스트 메서드>.log})에 적는 창구.
 *
 * <p>Hibernate 가 보낸 SQL · 바인딩 값 · JDBC 배치 로그는 자동으로 들어간다(스레드 이름과 함께).
 * 테스트는 각본의 단계 설명({@link #note})과 기대한 예외({@link #capture})만 적으면 된다.
 */
public final class Evidence {

    private Evidence() {
    }

    /** 각본의 단계나 관찰한 값을 한 줄 적는다. */
    public static void note(String message) {
        EvidenceRecorder.note(message);
    }

    /** {@link String#format} 형식으로 한 줄 적는다. */
    public static void note(String format, Object... args) {
        EvidenceRecorder.note(format.formatted(args));
    }

    /**
     * 예외가 나야 하는 동작을 실행하고, 난 예외를 돌려준다. cause 체인과 스택트레이스 전문을 증거에 남긴다.
     *
     * <pre>{@code
     * Throwable thrown = Evidence.capture("tx2 커밋", tx2::commit);
     * assertThat(ExceptionChain.typesOf(thrown)).containsExactly(…);
     * }</pre>
     *
     * @throws AssertionError 예외 없이 끝났을 때
     */
    public static Throwable capture(String label, ThrowingRunnable action) {
        try {
            action.run();
        } catch (Throwable thrown) {
            EvidenceRecorder.exception(label, thrown);
            return thrown;
        }
        EvidenceRecorder.note(label + ": 예외 없이 끝났다");
        throw new AssertionError(label + ": 예외를 기대했지만 정상 종료했다");
    }

    /** 이미 잡은 예외를 증거에 남긴다. */
    public static void exception(String label, Throwable thrown) {
        EvidenceRecorder.exception(label, thrown);
    }

    /**
     * 지금부터 SQL · 바인딩 · 배치 로그를 증거에 적지 않는다. 같은 SQL 이 수백 번 반복되는 시나리오에서
     * 처음 몇 회만 남기고 나머지를 줄일 때 쓴다. 메모와 예외는 계속 적는다. 테스트가 끝나면 저절로 풀린다.
     *
     * <p>멈춘 동안의 SQL 은 {@link #sql()} · {@link #sqlOf} 에도 들어가지 않는다.
     */
    public static void pauseSqlLog() {
        EvidenceRecorder.pauseSql(true);
    }

    /** {@link #pauseSqlLog()} 를 푼다. */
    public static void resumeSqlLog() {
        EvidenceRecorder.pauseSql(false);
    }

    /** 이 테스트에서 지금까지 Hibernate 가 보낸 SQL 전부(보낸 순서). */
    public static List<String> sql() {
        return EvidenceRecorder.statements().stream().map(EvidenceRecorder.SqlStatement::sql).toList();
    }

    /** 그중 이름이 {@code threadName} 인 스레드(예: {@code "tx2"})가 보낸 SQL. */
    public static List<String> sqlOf(String threadName) {
        return EvidenceRecorder.statements().stream()
            .filter(statement -> statement.thread().equals(threadName))
            .map(EvidenceRecorder.SqlStatement::sql)
            .toList();
    }
}
