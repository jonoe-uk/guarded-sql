plugins {
    java
    jacoco
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "dev.jonoe"
version = "0.1.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

repositories { mavenCentral() }

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("com.anthropic:anthropic-java:3.13.0")
    implementation("com.github.jsqlparser:jsqlparser:5.4")
    implementation("com.microsoft.sqlserver:mssql-jdbc:13.6.2.jre11")
    implementation("com.azure:azure-identity:1.19.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.10")
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
    implementation("org.yaml:snakeyaml")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The model registry is shared with the Python API: one models.yaml for both backends.
tasks.processResources {
    from("../api/app/models.yaml")
}

tasks.test {
    useJUnitPlatform()
    // Shared contract fixtures and the T-SQL DDL live outside this project.
    systemProperty("repo.root", rootDir.parentFile.absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    finalizedBy(tasks.jacocoTestReport)
}

// XML coverage for SonarQube Cloud.
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports { xml.required = true; html.required = false }
}

tasks.withType<JavaCompile> { options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xlint:-processing")) }

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootTestRun") {
    mainClass = "dev.jonoe.guardedsql.E2eApplication"
}
