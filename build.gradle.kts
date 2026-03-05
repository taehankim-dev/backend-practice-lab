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
}

extra["springModulithVersion"] = "2.0.3"

dependencies {
    dependencies {
    // 1. Core & Web (Spring Boot 4에서는 WebMvc가 더 경량화되었습니다)
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    // 2. Lombok (Java 21의 Record와 함께 사용 시 생산성 극대화)
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // 3. Documentation & Observability (Spring Boot 4 대응 버전)
    // 2026년 기준 SpringDoc 3.x는 OpenAPI 3.1과 Spring Boot 4를 완벽 지원합니다.
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.2")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    
    // 4. Spring Modulith (비즈니스 로직의 모듈화 및 시각화 연구용)
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    runtimeOnly("org.springframework.modulith:spring-modulith-actuator")
    runtimeOnly("org.springframework.modulith:spring-modulith-observability")

    // 5. Testing (JUnit 5 + Mockito + AssertJ가 포함된 통합 테스트 세트)
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    
    // 6. Advanced Testing (이직 시 기술적 깊이를 보여줄 도구들)
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1") // 아키텍처 규칙 검증
    testImplementation("org.awaitility:awaitility:4.2.2") // 가상 스레드 기반 비동기 테스트
    
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.modulith:spring-modulith-bom:${property("springModulithVersion")}")
	}
}

tasks.withType<JavaCompile> {
	options.encoding = "UTF-8"
}

tasks.withType<Test> {
	systemProperty("file.encoding", "UTF-8")
}
