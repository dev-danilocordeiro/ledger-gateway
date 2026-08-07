plugins {
	kotlin("jvm") version "2.3.21"
	kotlin("plugin.spring") version "2.3.21"
	id("org.springframework.boot") version "4.1.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "dev.danilocordeiro"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

// Testcontainers redis is used via a plain GenericContainer (no dedicated module),
// so only the core + junit-jupiter artifacts are needed.
val resilience4jVersion = "2.3.0"
val testcontainersVersion = "1.21.3"

// Spring Boot's BOM pins org.testcontainers:testcontainers to an old release whose
// bundled docker-java defaults to Docker API 1.32 and is rejected by newer daemons
// (minimum 1.40). Setting this property, rather than just the dependency versions
// above, is what makes the BOM also align the transitive docker-java-* modules —
// pinning testcontainers/junit-jupiter alone leaves those on the BOM's old version.
extra["testcontainers.version"] = testcontainersVersion

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-data-redis-reactive")
	implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
	implementation("org.springframework.boot:spring-boot-starter-webflux")
	implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")
	implementation("tools.jackson.module:jackson-module-kotlin")
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")

	// --- Resilience (circuit breaker, retry, timeout around downstream calls) ---
	implementation("io.github.resilience4j:resilience4j-spring-boot3:$resilience4jVersion")
	implementation("io.github.resilience4j:resilience4j-reactor:$resilience4jVersion")

	// --- Structured JSON logging ---
	implementation("net.logstash.logback:logstash-logback-encoder:8.1")

	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-data-redis-reactive-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")
	testImplementation("io.mockk:mockk:1.14.3")
	testImplementation("org.testcontainers:junit-jupiter:$testcontainersVersion")
	testImplementation("org.testcontainers:testcontainers:$testcontainersVersion")
	testImplementation("com.github.tomakehurst:wiremock-standalone:3.0.1")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
	compilerOptions {
		freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
	// Testcontainers 1.21.3 (the newest release available) bundles its own shaded
	// copy of docker-java-core, whose version-negotiation bootstrap probe is fixed at
	// its build time — bumping the external docker-java/testcontainers dependency
	// versions above has no effect on it. The daemon's minimum supported API is
	// higher than that probe's default, so it must be pinned explicitly.
	//
	// 1.44 rather than a higher value: this must stay within what GitHub Actions'
	// ubuntu-latest runners support, not just this machine's local Docker Engine,
	// which negotiates much higher (1.55) and made a too-aggressive pin here pass
	// locally while failing in CI with "no valid Docker environment" on every run.
	// ledger-core pins the same 1.44 against the same CI runner image.
	systemProperty("api.version", System.getenv("DOCKER_API_VERSION") ?: "1.44")
}
