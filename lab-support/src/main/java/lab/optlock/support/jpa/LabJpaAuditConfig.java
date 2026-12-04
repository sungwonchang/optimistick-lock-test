package lab.optlock.support.jpa;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

import java.util.Optional;

/**
 * 감사 컬럼({@code @CreatedDate} · {@code @CreatedBy} · {@code @LastModifiedDate} · {@code @LastModifiedBy}) 설정.
 *
 * <p>요청자는 지금 스레드 이름으로 채운다. 테스트가 트랜잭션마다 이름 붙인 스레드({@code tx1}, {@code tx2})를 쓰므로
 * {@code updated_by} 만 봐도 마지막에 쓴 쪽이 누구인지 알 수 있다.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaAuditing(auditorAwareRef = "labAuditorAware")
public class LabJpaAuditConfig {

    @Bean
    AuditorAware<String> labAuditorAware() {
        return () -> Optional.of(Thread.currentThread().getName());
    }
}
