package lab.optlock.testkit;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/** 테스트 도구의 빈. {@link LabTest} 가 가져온다. */
@TestConfiguration(proxyBeanMethods = false)
public class LabTestKitConfig {

    @Bean
    TxActors txActors(PlatformTransactionManager transactionManager, EntityManagerFactory entityManagerFactory,
                      DataSource dataSource) {
        return new TxActors(transactionManager,
            SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), dataSource);
    }
}
