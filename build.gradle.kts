plugins {
    java
    jacoco
}

group = "dev.afterstep"
version = "1.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    val paper = "io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT"
    compileOnly(paper)
    testImplementation(paper)
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.39.0")
    testImplementation("org.mockito:mockito-core:5.17.0")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

val releaseVersion = version.toString()
tasks.processResources {
    inputs.property("version", releaseVersion)
    filesMatching("plugin.yml") { expand("version" to releaseVersion) }
}

tasks.jar {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest.attributes("Implementation-Title" to project.name, "Implementation-Version" to releaseVersion)
}

jacoco { toolVersion = "0.8.13" }

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// Keep main classes and resources off this suite's classpath. The plugin must come from the JAR.
val smoke by sourceSets.creating
configurations[smoke.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[smoke.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val smokeTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Enable the packaged plugin on a simulated Paper server and exercise commands."
    testClassesDirs = smoke.output.classesDirs
    classpath = smoke.runtimeClasspath
    useJUnitPlatform()
    val plugin = tasks.jar.flatMap { it.archiveFile }
    inputs.file(plugin)
    systemProperty("afterstep.jar", plugin.get().asFile.absolutePath)
    systemProperty("afterstep.version", releaseVersion)
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.check { dependsOn(smokeTest) }
