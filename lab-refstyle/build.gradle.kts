plugins {
    `java-library`
}

// 참조 도메인 모듈과 같은 MapStruct 설정: 스프링 빈으로 만들고, 매핑하지 않은 타깃이 있으면 컴파일 오류.
tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.addAll(
        listOf(
            "-Amapstruct.suppressGeneratorTimestamp=true",
            "-Amapstruct.unmappedTargetPolicy=ERROR",
            "-Amapstruct.defaultComponentModel=spring",
        ),
    )
}

val mapstructVersion = "1.6.3"

dependencies {
    api(project(":lab-support"))

    implementation("org.mapstruct:mapstruct:$mapstructVersion")
    annotationProcessor("org.mapstruct:mapstruct-processor:$mapstructVersion")
    annotationProcessor("org.projectlombok:lombok-mapstruct-binding:0.2.0")

    testImplementation(testFixtures(project(":lab-support")))
}
