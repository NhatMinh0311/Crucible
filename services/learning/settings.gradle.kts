// Plugin (Spring Boot, dependency-management) cũng tải qua mirror Maven Central của Google trước: Gradle Plugin Portal
// chuyển hướng sang repo.maven.apache.org, nơi trả 429 Too Many Requests cho runner của GitHub Actions.
pluginManagement {
    repositories {
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "learning-service"

// Thư viện dùng chung của nền tảng (outbox, inbox, xác thực).
includeBuild("../../libs/java/crucible-platform")
