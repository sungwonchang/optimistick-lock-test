package lab.optlock.testkit;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 테스트 하나가 도는 동안 생긴 일을 모아 두는 곳. {@link EvidenceExtension} 이 테스트 전후로 열고 닫는다.
 *
 * <p>테스트는 한 번에 하나씩 돌지만 한 테스트 안에서 여러 스레드(tx1, tx2 …)가 함께 적으므로 모든 접근을 잠근다.
 */
final class EvidenceRecorder {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final int MAX_IDLE_LINES = 20_000;

    record Line(LocalTime at, String thread, String kind, String text) {

        String render() {
            String head = "%s [%-11s] %-9s ".formatted(TIME.format(at), thread, kind);
            String indent = " ".repeat(head.length());
            return head + text.replace("\n", "\n" + indent);
        }
    }

    record SqlStatement(String thread, String sql) {
    }

    record Snapshot(List<Line> lines, List<String> exceptionSummaries) {
    }

    private static final Object LOCK = new Object();
    private static final List<Line> lines = new ArrayList<>();
    private static final List<SqlStatement> statements = new ArrayList<>();
    private static final List<String> exceptionSummaries = new ArrayList<>();
    /** 테스트 밖(스프링 컨텍스트 기동 등)에서 들어온 로그. 스키마 생성 DDL 이 여기에 모인다. */
    private static final List<Line> idleLines = new ArrayList<>();
    private static boolean active;
    /** 켜져 있으면 테스트 중의 SQL · 바인딩 · 배치 로그를 적지 않는다(메모와 예외는 적는다). */
    private static boolean sqlPaused;

    private EvidenceRecorder() {
    }

    static void begin() {
        synchronized (LOCK) {
            lines.clear();
            statements.clear();
            exceptionSummaries.clear();
            sqlPaused = false;
            active = true;
        }
    }

    static void pauseSql(boolean paused) {
        synchronized (LOCK) {
            sqlPaused = paused;
        }
    }

    static Snapshot end() {
        synchronized (LOCK) {
            active = false;
            return new Snapshot(List.copyOf(lines), List.copyOf(exceptionSummaries));
        }
    }

    static List<Line> drainIdleLines() {
        synchronized (LOCK) {
            List<Line> drained = List.copyOf(idleLines);
            idleLines.clear();
            return drained;
        }
    }

    static void onLog(String thread, String logger, String message) {
        String kind;
        if (logger.equals("org.hibernate.SQL")) {
            kind = "SQL";
        } else if (logger.startsWith("org.hibernate.orm.jdbc.bind")) {
            kind = "BIND";
        } else if (logger.startsWith("org.hibernate.orm.jdbc.batch")) {
            kind = "BATCH";
        } else {
            kind = "LOG";
        }
        synchronized (LOCK) {
            Line line = new Line(LocalTime.now(), thread, kind, message);
            if (active) {
                if (sqlPaused) {
                    return;
                }
                lines.add(line);
                if (kind.equals("SQL")) {
                    statements.add(new SqlStatement(thread, message));
                }
            } else if (idleLines.size() < MAX_IDLE_LINES) {
                idleLines.add(line);
            }
        }
    }

    static void note(String message) {
        add("NOTE", message);
    }

    static void exception(String label, Throwable thrown) {
        String text = label + "\n"
            + ExceptionChain.describe(thrown) + "\n"
            + "---- stack trace ----\n"
            + ExceptionChain.stackTrace(thrown);
        synchronized (LOCK) {
            add("EXCEPTION", text);
            exceptionSummaries.add(label + " => " + String.join(" <- ", ExceptionChain.typeNamesOf(thrown)));
        }
    }

    static List<SqlStatement> statements() {
        synchronized (LOCK) {
            return List.copyOf(statements);
        }
    }

    private static void add(String kind, String text) {
        synchronized (LOCK) {
            Line line = new Line(LocalTime.now(), Thread.currentThread().getName(), kind, text);
            if (active) {
                lines.add(line);
            } else if (idleLines.size() < MAX_IDLE_LINES) {
                idleLines.add(line);
            }
        }
    }
}
