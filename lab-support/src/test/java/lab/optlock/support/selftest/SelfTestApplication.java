package lab.optlock.support.selftest;

import lab.optlock.support.jpa.LabJpaAuditConfig;
import lab.optlock.support.jpa.LabJpaRepository;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** 테스트 도구 자체를 확인하는 테스트용 부트 설정. */
@SpringBootApplication
@EnableJpaRepositories(repositoryBaseClass = LabJpaRepository.class)
@Import(LabJpaAuditConfig.class)
public class SelfTestApplication {
}
