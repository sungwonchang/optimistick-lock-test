package lab.optlock.refstyle;

import lab.optlock.support.jpa.LabJpaAuditConfig;
import lab.optlock.support.jpa.LabJpaRepository;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * 참조 도메인 모듈 방식으로 가설을 검증하는 모듈의 부트 설정.
 *
 * <p>방식: 테이블 하나에 층 하나(entity · model · mapper · repository · service). 엔티티는 키를 직접 받고
 * 다른 테이블과 연관관계를 맺지 않으며 {@code @Version} 이 없다. 수정은 "조회 → 매퍼로 덮어쓰기 → 변경 감지"다.
 */
@SpringBootApplication
@EnableJpaRepositories(repositoryBaseClass = LabJpaRepository.class)
@Import(LabJpaAuditConfig.class)
public class RefstyleLabApplication {
}
