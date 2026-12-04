package lab.optlock.testkit;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 검증 테스트의 기본 구성: 실제 DB 에 붙는 {@code @SpringBootTest} + 테스트 도구 빈({@link TxActors}) + 증거 파일 기록.
 *
 * <p>테스트를 트랜잭션으로 감싸지 않는다. 테스트가 넣은 데이터는 실제로 커밋되므로 준비 단계에서 직접 지우고 넣는다.
 *
 * <p>설정을 바꿔 돌릴 때는 {@link #properties} 를 쓴다. 값이 다르면 스프링 컨텍스트가 따로 뜬다.
 * <pre>{@code
 * @LabTest(properties = LabProps.JDBC_BATCH_OFF)   // hibernate.jdbc.batch_size=0
 * class StaleRowWithoutBatchTest extends AbstractStaleRowScenarios { }
 * }</pre>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest
@Import(LabTestKitConfig.class)
@ExtendWith(EvidenceExtension.class)
public @interface LabTest {

    @AliasFor(annotation = SpringBootTest.class, attribute = "properties")
    String[] properties() default {};

    @AliasFor(annotation = SpringBootTest.class, attribute = "classes")
    Class<?>[] classes() default {};
}
