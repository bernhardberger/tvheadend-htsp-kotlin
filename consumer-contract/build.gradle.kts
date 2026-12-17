import java.security.MessageDigest
import java.util.HexFormat
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

val htspVersion = Regex("""(?m)^version = "([^"]+)"[ \t]*$""")
    .findAll(file("../build.gradle.kts").readText())
    .singleOrNull()
    ?.groupValues
    ?.get(1)
    ?: error("The root project must declare exactly one literal version")

// Compile these call sites against the immutable release, then execute their
// unchanged bytecode against the staged candidate on the ordinary test classpath.
val baseline = sourceSets.create("rc2Baseline")
val stableBaseline = sourceSets.create("stableBaseline")

dependencies {
    implementation(libs.htsp) {
        version { strictly(htspVersion) }
    }
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
    add(baseline.compileOnlyConfigurationName, "at.bernhardberger.tvheadend:htsp:1.0.0-rc.2")
    testImplementation(baseline.output)
    add(stableBaseline.compileOnlyConfigurationName, "at.bernhardberger.tvheadend:htsp:1.0.0")
    testImplementation(stableBaseline.output)
}

fun verifyBaseline(source: SourceSet, release: String, sha256: String, taskName: String) {
    val baselineClasspath = configurations.named(source.compileClasspathConfigurationName)
    val verify = tasks.register(taskName) {
        group = "verification"
        description = "Verifies that legacy call sites compile against the immutable $release release."
        inputs.files(baselineClasspath)
        doLast {
            val baselineJar = inputs.files.single { it.name == "htsp-$release.jar" }
            val digest = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(baselineJar.readBytes()),
            )
            check(digest == sha256) { "The compatibility baseline is not the published $release JAR" }
        }
    }
    tasks.named(source.getCompileTaskName("kotlin")) { dependsOn(verify) }
}

// Published SHA-256 values recorded in docs/versioning.md.
verifyBaseline(
    baseline, "1.0.0-rc.2", "6f01e013a0230a103dd8293a536a817e7ecfd2699421511543a5a886c50eafa3",
    "verifyBaselineArtifact",
)
verifyBaseline(
    stableBaseline, "1.0.0", "72bb46c9481a938ecfce1c5fa2b8d37f3dd1d851b2cf428bc1577494d5d12686",
    "verifyStableBaselineArtifact",
)

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    compilerOptions.freeCompilerArgs.add("-Xjdk-release=17")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.register("verifyConsumerDependencyGraph") {
    group = "verification"
    description = "Runs the staged runtime contract and verifies the resolved HTSP JAR bytes."
    dependsOn("test")

    doLast {
        val htspGroup = "at.bernhardberger.tvheadend"
        val htspModule = "htsp"
        val resolvedHtspJar = configurations.getByName("testRuntimeClasspath")
            .incoming.artifacts.artifacts.single { artifact ->
                val identifier = artifact.id.componentIdentifier as? ModuleComponentIdentifier
                identifier?.group == htspGroup &&
                    identifier.module == htspModule &&
                    identifier.version == htspVersion
            }
            .file
        val stagedHtspJar = rootDir.resolve(
            "../build/local-maven/at/bernhardberger/tvheadend/htsp/" +
                "$htspVersion/htsp-$htspVersion.jar",
        )
        check(stagedHtspJar.isFile) { "The staged HTSP JAR is missing: $stagedHtspJar" }
        val stagedDigest = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(stagedHtspJar.readBytes()),
        )
        val expectedDigest = stagedHtspJar.parentFile
            .resolve("${stagedHtspJar.name}.sha256")
            .readText()
            .trim()
        check(stagedDigest == expectedDigest) { "The staged HTSP JAR checksum differs from its sidecar" }
        check(resolvedHtspJar.readBytes().contentEquals(stagedHtspJar.readBytes())) {
            "The resolved HTSP JAR bytes differ from the staged JAR: $resolvedHtspJar"
        }
    }
}
