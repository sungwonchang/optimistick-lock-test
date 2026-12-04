plugins {
    `java-library`
}

dependencies {
    api(project(":lab-support"))

    testImplementation(testFixtures(project(":lab-support")))
}
