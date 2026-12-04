package lab.optlock.testkit;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 예외의 cause 체인을 다루는 도구.
 *
 * <p>낙관적 락 예외는 메시지만 보면 "버전 충돌"과 "처리 건수 0"을 구분할 수 없다.
 * 그래서 테스트는 체인 전체의 클래스를 단언하고, 증거 파일에는 체인과 스택트레이스 전문을 남긴다.
 */
public final class ExceptionChain {

    private ExceptionChain() {
    }

    /** 던져진 예외부터 맨 안쪽 cause 까지 차례로. */
    public static List<Throwable> of(Throwable thrown) {
        List<Throwable> chain = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = thrown; current != null && seen.add(current); current = current.getCause()) {
            chain.add(current);
        }
        return List.copyOf(chain);
    }

    /** 체인의 클래스들. {@code assertThat(typesOf(t)).containsExactly(A.class, B.class)} 처럼 쓴다. */
    public static List<Class<?>> typesOf(Throwable thrown) {
        return of(thrown).stream().<Class<?>>map(Throwable::getClass).toList();
    }

    /** 체인의 클래스 전체 이름들. */
    public static List<String> typeNamesOf(Throwable thrown) {
        return of(thrown).stream().map(throwable -> throwable.getClass().getName()).toList();
    }

    /** 체인에서 {@code type} 인(하위 타입 포함) 첫 예외. */
    public static <X extends Throwable> Optional<X> find(Throwable thrown, Class<X> type) {
        return of(thrown).stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    /** 체인에 있는 첫 {@link SQLException} 의 SQLState. 예) {@code 40001}(직렬화 실패), {@code 55P03}(잠금 획득 실패), {@code 23505}(유니크 위반) */
    public static Optional<String> sqlState(Throwable thrown) {
        return find(thrown, SQLException.class).map(SQLException::getSQLState);
    }

    /** 체인을 한 줄에 하나씩 {@code 클래스명: 메시지} 로 적는다. */
    public static String describe(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        List<Throwable> chain = of(thrown);
        for (int i = 0; i < chain.size(); i++) {
            Throwable current = chain.get(i);
            text.append(i == 0 ? "" : "  ".repeat(i) + "caused by ")
                .append(current.getClass().getName())
                .append(": ")
                .append(firstLine(current.getMessage()));
            if (current instanceof SQLException sqlException) {
                text.append(" [SQLState=").append(sqlException.getSQLState()).append(']');
            }
            text.append('\n');
        }
        return text.toString().stripTrailing();
    }

    /** 스택트레이스 전문. */
    public static String stackTrace(Throwable thrown) {
        StringWriter writer = new StringWriter();
        thrown.printStackTrace(new PrintWriter(writer));
        return writer.toString().stripTrailing();
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "(no message)";
        }
        return message.replace("\r", "").replace("\n", " | ");
    }
}
