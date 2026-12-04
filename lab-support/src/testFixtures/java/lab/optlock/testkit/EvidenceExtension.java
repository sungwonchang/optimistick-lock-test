package lab.optlock.testkit;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.SpringBootVersion;
import org.springframework.context.ApplicationContext;
import org.springframework.core.SpringVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 테스트마다 증거 파일을 쓴다.
 *
 * <ul>
 *   <li>{@code evidence/<모듈>/<테스트 클래스>/<테스트 메서드>.log} — 실행 환경, 각본 메모, SQL · 바인딩 · 배치 로그, 예외 체인과 스택트레이스</li>
 *   <li>{@code evidence/<모듈>/<테스트 클래스>/_context-startup.log} — 스프링 컨텍스트가 뜰 때 나간 SQL(테이블 생성 DDL)</li>
 *   <li>{@code evidence/<모듈>/SUMMARY.md} — 이번 실행에서 돈 테스트의 결과와 기록된 예외 체인</li>
 * </ul>
 *
 * <p>{@link LabTest} 에 이미 붙어 있다.
 */
public final class EvidenceExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

    private record Outcome(String testClass, String testName, String displayName, boolean passed,
                           List<String> exceptions, String file) {
    }

    private static final List<Outcome> OUTCOMES = new ArrayList<>();
    private static final Map<Integer, String> ENVIRONMENTS = new ConcurrentHashMap<>();

    private static final String RULE = "=".repeat(100);

    @Override
    public void beforeAll(ExtensionContext context) {
        deleteRecursively(classDir(context));
    }

    @Override
    public void beforeEach(ExtensionContext context) throws IOException {
        // 컨텍스트가 아직 없으면 여기서 뜬다. 그때 나간 DDL 은 "테스트 밖" 로그로 모여 있다.
        String environment = environmentOf(context);
        context.getStore(ExtensionContext.Namespace.create(EvidenceExtension.class)).put("environment", environment);

        List<EvidenceRecorder.Line> startup = EvidenceRecorder.drainIdleLines();
        if (!startup.isEmpty()) {
            List<String> text = new ArrayList<>();
            text.add(RULE);
            text.add("스프링 컨텍스트 기동 중 나간 SQL (테이블 생성 DDL 포함)");
            text.addAll(environment.lines().map(line -> "ENV     " + line).toList());
            text.add(RULE);
            startup.forEach(line -> text.add(line.render()));
            write(classDir(context).resolve("_context-startup.log"), text);
        }
        EvidenceRecorder.begin();
    }

    @Override
    public void afterEach(ExtensionContext context) throws IOException {
        EvidenceRecorder.Snapshot snapshot = EvidenceRecorder.end();
        Throwable failure = context.getExecutionException().orElse(null);
        String environment = context.getStore(ExtensionContext.Namespace.create(EvidenceExtension.class))
            .getOrDefault("environment", String.class, "(unknown)");

        String testClass = context.getRequiredTestClass().getName();
        String testName = testName(context);

        List<String> text = new ArrayList<>();
        text.add(RULE);
        text.add("TEST    " + testClass + "#" + context.getRequiredTestMethod().getName());
        text.add("NAME    " + context.getDisplayName());
        text.add("RESULT  " + (failure == null ? "PASSED" : "FAILED"));
        text.addAll(environment.lines().map(line -> "ENV     " + line).toList());
        text.add(RULE);
        snapshot.lines().forEach(line -> text.add(line.render()));
        if (failure != null) {
            text.add(RULE);
            text.add("TEST FAILURE");
            text.add(ExceptionChain.stackTrace(failure));
        }

        Path file = classDir(context).resolve(sanitize(testName) + ".log");
        write(file, text);

        synchronized (OUTCOMES) {
            OUTCOMES.add(new Outcome(testClass, testName, context.getDisplayName(), failure == null,
                snapshot.exceptionSummaries(), moduleDir().relativize(file).toString().replace('\\', '/')));
        }
    }

    @Override
    public void afterAll(ExtensionContext context) throws IOException {
        // 클래스가 끝날 때마다 지금까지의 결과 전체로 다시 쓴다. 마지막 클래스가 끝나면 이번 실행의 전체 요약이 남는다.
        List<Outcome> outcomes;
        synchronized (OUTCOMES) {
            outcomes = OUTCOMES.stream()
                .sorted(Comparator.comparing((Outcome outcome) -> simpleName(outcome.testClass()))
                    .thenComparing(Outcome::testName))
                .toList();
        }
        List<String> text = new ArrayList<>();
        text.add("# " + moduleName() + " — 테스트 실행 요약");
        text.add("");
        text.add("이번 실행에서 돈 테스트만 담긴다. 예외 열은 테스트가 `Evidence.capture` 로 기록한 예외의 cause 체인이다.");
        text.add("");
        text.add("| 테스트 | 무엇을 확인하나 | 결과 | 기록된 예외 (바깥 <- 안쪽) |");
        text.add("|---|---|---|---|");
        for (Outcome outcome : outcomes) {
            String exceptions = outcome.exceptions().isEmpty()
                ? "(예외 없음)"
                : String.join("<br>", outcome.exceptions().stream().map(EvidenceExtension::shorten).toList());
            text.add("| [`%s.%s`](%s) | %s | %s | %s |".formatted(
                simpleName(outcome.testClass()), outcome.testName(), outcome.file().replace(" ", "%20"),
                escape(outcome.displayName()),
                outcome.passed() ? "PASSED" : "**FAILED**",
                escape(exceptions)));
        }
        write(moduleDir().resolve("SUMMARY.md"), text);
    }

    // --- 실행 환경 ---

    private static String environmentOf(ExtensionContext context) {
        try {
            ApplicationContext applicationContext = SpringExtension.getApplicationContext(context);
            return ENVIRONMENTS.computeIfAbsent(System.identityHashCode(applicationContext),
                key -> describeEnvironment(applicationContext));
        } catch (RuntimeException e) {
            return "(실행 환경을 읽지 못했다: " + e + ")";
        }
    }

    private static String describeEnvironment(ApplicationContext applicationContext) {
        StringBuilder text = new StringBuilder();
        text.append("Spring Boot ").append(SpringBootVersion.getVersion())
            .append(" | Spring Framework ").append(SpringVersion.getVersion())
            .append(" | Spring Data JPA ").append(JpaRepository.class.getPackage().getImplementationVersion())
            .append(" | Hibernate ORM ").append(org.hibernate.Version.getVersionString())
            .append(" | JDK ").append(Runtime.version())
            .append('\n');

        DataSource dataSource = applicationContext.getBean(DataSource.class);
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            text.append(metaData.getDatabaseProductName()).append(' ').append(metaData.getDatabaseProductVersion())
                .append(" | ").append(metaData.getDriverName()).append(' ').append(metaData.getDriverVersion());
            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("show transaction_isolation")) {
                resultSet.next();
                text.append(" | 기본 격리수준 ").append(resultSet.getString(1));
            }
            connection.rollback();
        } catch (Exception e) {
            text.append("(DB 정보를 읽지 못했다: ").append(e).append(')');
        }
        text.append('\n');

        Map<String, Object> properties = applicationContext.getBean(EntityManagerFactory.class).getProperties();
        text.append("hibernate.jdbc.batch_size=").append(properties.get("hibernate.jdbc.batch_size"))
            .append(" | hibernate.order_updates=").append(properties.get("hibernate.order_updates"))
            .append(" | hibernate.order_inserts=").append(properties.get("hibernate.order_inserts"));
        return text.toString();
    }

    // --- 파일 ---

    private static String moduleName() {
        return System.getProperty("lab.module", "unknown-module");
    }

    private static Path moduleDir() {
        return Path.of(System.getProperty("lab.evidence.dir", "evidence")).resolve(moduleName());
    }

    private static Path classDir(ExtensionContext context) {
        return moduleDir().resolve(sanitize(simpleName(context.getRequiredTestClass().getName())));
    }

    /** 메서드 이름. 파라미터 테스트처럼 한 메서드가 여러 번 돌면 회차를 붙인다({@code method_2}). */
    private static String testName(ExtensionContext context) {
        String method = context.getRequiredTestMethod().getName();
        String marker = "[test-template-invocation:#";
        String uniqueId = context.getUniqueId();
        int start = uniqueId.lastIndexOf(marker);
        if (start < 0) {
            return method;
        }
        int end = uniqueId.indexOf(']', start);
        return method + "_" + uniqueId.substring(start + marker.length(), end);
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1).replace('$', '.');
    }

    private static String sanitize(String name) {
        String sanitized = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return sanitized.length() > 150 ? sanitized.substring(0, 150) : sanitized;
    }

    private static String shorten(String exceptionSummary) {
        // "라벨 => a.b.C <- d.e.F" 에서 패키지를 떼어 표를 읽기 쉽게 한다. 전체 이름은 로그 파일에 있다.
        int arrow = exceptionSummary.indexOf(" => ");
        if (arrow < 0) {
            return exceptionSummary;
        }
        String label = exceptionSummary.substring(0, arrow);
        String chain = Stream.of(exceptionSummary.substring(arrow + 4).split(" <- "))
            .map(EvidenceExtension::simpleName)
            .reduce((left, right) -> left + " <- " + right)
            .orElse("");
        return label + " => " + chain;
    }

    private static String escape(String cell) {
        return cell.replace("|", "\\|");
    }

    private static void write(Path file, List<String> lines) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
    }

    /**
     * 지난 실행의 증거를 지운다. 지우지 못한 것(다른 프로그램이 폴더를 열어 둔 경우 등)은 넘어간다 —
     * 같은 이름의 파일은 어차피 이번 실행이 덮어쓴다.
     */
    private static void deleteRecursively(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException | UncheckedIOException ignored) {
            // best effort
        }
    }
}
