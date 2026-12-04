import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    runtimeOnly("org.postgresql:postgresql")

    // 테스트 도구(src/testFixtures): 동시성 각본(TxActor), 증거 수집(Evidence), 예외 체인 도구(ExceptionChain)
    testFixturesApi(platform(SpringBootPlugin.BOM_COORDINATES))
    testFixturesApi("org.springframework.boot:spring-boot-starter-test")
    testFixturesApi("org.springframework.boot:spring-boot-starter-data-jpa")
    // 테스트가 예외 체인 단언에 PSQLException 을 직접 쓰므로 api 로 내보낸다.
    testFixturesApi("org.postgresql:postgresql")
    testFixturesImplementation("ch.qos.logback:logback-classic")
}
