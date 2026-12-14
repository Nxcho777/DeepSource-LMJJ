plugins {
    java
    id("org.springframework.boot") version "4.0.10"
}

repositories { mavenCentral() }

sourceSets.main { java.srcDir("../security/src/main/java") }

java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.0.10"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.21.9"))
    implementation(platform("org.apache.logging.log4j:log4j-bom:2.26.1"))
    implementation(platform("io.opentelemetry:opentelemetry-bom:1.67.0"))
    constraints {
        implementation("com.google.guava:guava:33.8.0-jre")
    }
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("com.google.firebase:firebase-admin:9.12.0") {
        exclude(group = "com.google.cloud", module = "google-cloud-storage")
    }
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
