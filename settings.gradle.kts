pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // JDK 25 toolchain 자동 프로비저닝 (로컬에 없으면 내려받는다)
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "optimistic-lock-lab"

// 공용 설정(JPA·DataSource)과 테스트 도구(동시성 각본, 증거 수집)
include("lab-support")
// 일반 JPA 형태(생성형 @Id, @OneToMany orphanRemoval, @SecondaryTable …)로 가설 T1~T8 을 검증
include("lab-classic")
// 참조 도메인 모듈 방식(키 직접 할당, 연관관계 없음, 모델↔엔티티 매퍼, 층 서비스)으로 같은 질문을 검증
include("lab-refstyle")
