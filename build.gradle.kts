plugins {
	java
	id("org.springframework.boot") version "4.0.3"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.dev.lab"
version = "0.0.1-SNAPSHOT"
description = "Practice project for Backend"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

configurations {
	compileOnly {
		extendsFrom(configurations.annotationProcessor.get())
	}
}

repositories {
	mavenCentral()
	maven { url = uri("https://repo.spring.io/milestone") }
}

extra["springModulithVersion"] = "2.0.3"
extra["springCloudAwsVersion"] = "4.0.0-M1"
extra["testcontainersVersion"] = "1.21.4"

dependencies {
    // Core & Web (Spring Boot 4에서는 WebMvc가 더 경량화되었습니다)
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    // JPA & Database
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    runtimeOnly("com.mysql:mysql-connector-j")

    // Cache
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("com.github.ben-manes.caffeine:caffeine")

    // Lombok (Java 21의 Record와 함께 사용 시 생산성 극대화)
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Documentation & Observability (Spring Boot 4 대응 버전)
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.2")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    
    // Spring Modulith (비즈니스 로직의 모듈화 및 시각화 연구용)
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    runtimeOnly("org.springframework.modulith:spring-modulith-actuator")
    runtimeOnly("org.springframework.modulith:spring-modulith-observability")

    // Testing (JUnit 5 + Mockito + AssertJ 기반 통합 테스트)
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Spring Boot 4.0 모듈 분리: @WebMvcTest, MockMvc 슬라이스 테스트 포함
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    
    // Advanced Testing (이직 시 기술적 깊이를 보여줄 도구들)
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1") // 아키텍처 규칙 검증
    testImplementation("org.awaitility:awaitility:4.2.2") // 가상 스레드 기반 비동기 테스트

    // Spring Cloud AWS (4.0.0-M1 - Spring Boot 4.x 호환)
    implementation("io.awspring.cloud:spring-cloud-aws-starter")
    implementation("io.awspring.cloud:spring-cloud-aws-starter-s3")
    implementation("io.awspring.cloud:spring-cloud-aws-secrets-manager")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // In-memory DB for testing
    testImplementation("com.h2database:h2")

    // Redis (2단계 - 분산 락, 캐싱 실습)
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.redisson:redisson:3.39.0")

    // PostgreSQL (2단계 - DB 레벨 비관적/낙관적 락 실습)
    runtimeOnly("org.postgresql:postgresql")

    // Testcontainers (테스트 시 Docker로 실제 Redis 컨테이너를 띄워 검증 — 별도 Redis 설치 불필요)
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.modulith:spring-modulith-bom:${property("springModulithVersion")}")
		mavenBom("io.awspring.cloud:spring-cloud-aws-dependencies:${property("springCloudAwsVersion")}")
		mavenBom("org.testcontainers:testcontainers-bom:${property("testcontainersVersion")}")
	}
}

tasks.withType<JavaCompile> {
	options.encoding = "UTF-8"
}

tasks.withType<Test> {
	systemProperty("file.encoding", "UTF-8")
    jvmArgs("-XX:+EnableDynamicAgentLoading")
    useJUnitPlatform()
    testLogging {
        showStandardStreams = true // System.out.println 등 stdout/stderr를 터미널에 그대로 출력
        events("passed", "failed", "skipped")
    }
}
