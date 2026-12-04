package lab.optlock.classic;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 일반 JPA 형태(생성형 {@code @Id}, {@code @OneToMany} + orphanRemoval, {@code @SecondaryTable} …)로 가설을 검증하는 모듈의 부트 설정.
 *
 * <p>엔티티와 리포지토리는 이 패키지 아래에 둔다. 테이블은 {@code @Table(schema = "lab_classic", …)} 로 만든다.
 */
@SpringBootApplication
public class ClassicLabApplication {
}
