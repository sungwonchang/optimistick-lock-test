import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.springframework.boot.gradle.plugin.SpringBootPlugin
import java.time.Duration

plugins {
    // Spring Boot 버전의 단일 출처. 라이브러리 모듈뿐이라 bootJar 는 만들지 않고 BOM 좌표만 쓴다.
    id("org.springframework.boot") version "4.2.0" apply false
}

// 레인: 같은 작업 폴더에서 호스트 빌드와 Docker 빌드(또는 병렬 작업)가 서로의 산출물을 덮어쓰지 않게
// build 디렉터리를 나눈다. `local/lane.sh <이름> …` 이 --project-cache-dir 과 함께 넘긴다.
val lane: String? = providers.gradleProperty("lab.lane").orNull

val evidenceDir: String = rootProject.layout.projectDirectory.dir("evidence").asFile.absolutePath

allprojects {
    if (lane != null) {
        layout.buildDirectory.set(layout.projectDirectory.dir("build-lane-$lane"))
    }
}

subprojects {
    apply(plugin = "java-library")

    group = "lab.optlock"
    version = "0.0.1-SNAPSHOT"

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:unchecked"))
    }

    dependencies {
        // 버전은 Spring Boot BOM 이 정한다(Hibernate, Spring Data JPA, pgjdbc, JUnit, Lombok …).
        "api"(platform(SpringBootPlugin.BOM_COORDINATES))
        "annotationProcessor"(platform(SpringBootPlugin.BOM_COORDINATES))
        "testAnnotationProcessor"(platform(SpringBootPlugin.BOM_COORDINATES))

        "compileOnly"("org.projectlombok:lombok")
        "annotationProcessor"("org.projectlombok:lombok")
        "testCompileOnly"("org.projectlombok:lombok")
        "testAnnotationProcessor"("org.projectlombok:lombok")

        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()

        // 증거 로그(evidence/)를 매번 새로 만든다. 이전 실행 결과를 재사용하지 않는다.
        outputs.upToDateWhen { false }
        // 테스트끼리 같은 테이블을 쓰므로 한 JVM 에서 차례로 돌린다.
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(20))

        jvmArgs("-XX:+EnableDynamicAgentLoading", "--enable-native-access=ALL-UNNAMED")
        minHeapSize = "256m"
        maxHeapSize = "1g"

        // 예외 메시지를 OS 로캘과 무관하게 영어로 고정한다(단언이 메시지를 비교한다).
        systemProperty("user.language", "en")
        systemProperty("user.country", "US")

        systemProperty("lab.evidence.dir", evidenceDir)
        systemProperty("lab.module", project.name)

        testLogging {
            events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
            exceptionFormat = TestExceptionFormat.FULL
            showStandardStreams = false
        }
    }
}
