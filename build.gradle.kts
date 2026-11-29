// CleanLanka MAS - build definition.
// Verified dependency versions are recorded in README.md ("Verified versions").

plugins {
    java
    application
}

group = "lk.cleanlanka"
version = "1.0.0"

val madkitVersion = "6.0.5"
val javafxVersion = "25.0.5"
val jacksonVersion = "2.22.4"
val junitVersion = "5.14.4"

if (JavaVersion.current() < JavaVersion.VERSION_25) {
    throw GradleException(
        "CleanLanka MAS targets JDK 25. Gradle is running on ${JavaVersion.current()}. " +
            "Set JAVA_HOME to a JDK 25 installation (see README.md)."
    )
}

// JavaFX ships platform-specific jars; pick the classifier for the build machine.
val javafxPlatform: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val aarch = arch.contains("aarch64") || arch.contains("arm64")
    when {
        os.contains("win") -> "win"
        os.contains("mac") -> if (aarch) "mac-aarch64" else "mac"
        else -> if (aarch) "linux-aarch64" else "linux"
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.fmichel:madkit:$madkitVersion")
    for (module in listOf("base", "graphics", "controls")) {
        implementation("org.openjfx:javafx-$module:$javafxVersion:$javafxPlatform")
    }
    implementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Keep every JavaFX module on one version (MaDKit's POM asks for "25").
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.openjfx") {
            useVersion(javafxVersion)
        }
    }
}

tasks.processResources {
    val props = mapOf(
        "appVersion" to project.version.toString(),
        "madkitVersion" to madkitVersion,
        "javafxVersion" to javafxVersion,
        "jacksonVersion" to jacksonVersion,
        "junitVersion" to junitVersion
    )
    inputs.properties(props)
    filesMatching("cleanlanka-version.properties") {
        expand(props)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

val commonJvmArgs = listOf(
    "--enable-native-access=ALL-UNNAMED",
    "--sun-misc-unsafe-memory-access=allow",
    "-Dfile.encoding=UTF-8"
)

application {
    mainClass = "lk.cleanlanka.mas.Main"
    applicationDefaultJvmArgs = commonJvmArgs
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

tasks.test {
    useJUnitPlatform()
    jvmArgs(commonJvmArgs + listOf("-Djava.awt.headless=true"))
    maxHeapSize = "1g"
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Two-agent MaDKit messaging check (stage 1 verification).
tasks.register<JavaExec>("verifyMessaging") {
    group = "verification"
    description = "Runs two real MaDKit agents that exchange a message."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "lk.cleanlanka.mas.verify.MinimalMessagingExample"
    jvmArgs(commonJvmArgs + listOf("-Djava.awt.headless=true"))
}

// Scripted GUI exercise: fires the real dashboard controls, saves PNG snapshots and a report.
tasks.register<JavaExec>("uiSelfTest") {
    group = "verification"
    description = "Opens the dashboard, exercises every control, writes build/ui-selftest/ui-selftest-report.txt."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "lk.cleanlanka.mas.Main"
    workingDir = rootDir
    jvmArgs(commonJvmArgs + listOf("-Dcleanlanka.uiSelfTest=build/ui-selftest"))
}

// Headless run of a scenario/experiment, writing JSON + CSV to runs/.
tasks.register<JavaExec>("runHeadless") {
    group = "application"
    description = "Runs a simulation without the GUI. Use --args=\"--experiment coordinated --seed 42\"."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "lk.cleanlanka.mas.cli.HeadlessMain"
    workingDir = rootDir
    jvmArgs(commonJvmArgs + listOf("-Djava.awt.headless=true"))
}
