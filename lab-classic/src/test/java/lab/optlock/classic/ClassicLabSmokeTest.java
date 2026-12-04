package lab.optlock.classic;

import lab.optlock.testkit.LabTest;
import lab.optlock.testkit.TxActors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 모듈의 스프링 컨텍스트가 뜨고 검증 대상 DB(PostgreSQL 17)에 붙는지 확인한다.
 */
@LabTest
class ClassicLabSmokeTest {

    @Autowired
    TxActors actors;

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName("컨텍스트가 뜨고 PostgreSQL 17 에 붙는다")
    void connectsToPostgres17() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        String version = actors.callInTx(() -> jdbc.queryForObject("show server_version", String.class));

        assertThat(version).startsWith("17.");
    }
}
