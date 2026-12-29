/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

plugins {
    id("petek.kotlin-jvm")
    application
}

dependencies {
    implementation(project(":core:sqlite"))
    implementation(project(":features:campaign"))
    implementation(project(":features:identity"))
    implementation(project(":features:evidence"))
    implementation(project(":features:mail"))
    implementation(project(":features:oracle"))
    implementation(project(":features:browser"))
    implementation(project(":features:llm"))
    implementation(project(":features:agent"))
    implementation(project(":features:verification"))
    implementation(project(":features:orchestration"))
    implementation(project(":features:reporting"))
    implementation(project(":features:capacity"))
    implementation(project(":features:dashboard"))
    implementation(project(":features:explorer"))
    implementation(project(":features:scenarios"))
    implementation(project(":features:ownership"))
    // Read-only `db` checks of the owner's PostgreSQL databases (`PETEK_SQL_URL_<NAME>`); loaded by JDBC at run time.
    runtimeOnly(libs.postgresql)
    implementation(libs.clikt)
    // The explorer's stored answers (a small JSON file next to the evidence).
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mordant)
    implementation(libs.kotlin.logging)
    // Compile access: the MDC helper and the programmatic log setup (log directory from the configuration).
    implementation(libs.logback.classic)
    testImplementation(testFixtures(project(":core:domain")))
    testImplementation(testFixtures(project(":features:browser")))
    testImplementation(testFixtures(project(":features:llm")))
    testImplementation(testFixtures(project(":features:evidence")))
    testImplementation(testFixtures(project(":features:identity")))
    testImplementation(testFixtures(project(":features:explorer")))
    testImplementation(testFixtures(project(":features:scenarios")))
    testImplementation(testFixtures(project(":features:oracle")))
    testImplementation(testFixtures(project(":features:ownership")))
    testImplementation(project(":testing:fake-target"))
    // The panel end-to-end test drives the real page in Chromium and takes screenshots (tag "e2e").
    testImplementation(libs.playwright)
    // A real IMAP inbox for the e2e test of sign-up codes read over IMAP (test only; see features/mail).
    testImplementation(libs.greenmail) {
        exclude(group = "junit", module = "junit")
        exclude(group = "org.eclipse.angus", module = "jakarta.mail")
    }
}

application {
    mainClass.set("az.petek.app.MainKt")
    applicationName = "petek"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

// What every distribution carries besides the jars: the licence, the user documentation, the configuration template,
// the example scenarios and the target contract.
fun CopySpec.distributionDocuments() {
    from(rootProject.file("LICENSE"))
    from(rootProject.file("NOTICE"))
    from(rootProject.file("README.md"))
    from(rootProject.file("README.az.md"))
    from(rootProject.file(".env.example"))
    into("scenarios") { from(rootProject.file("scenarios")) }
    into("docs") {
        from(rootProject.file("docs/TARGET_CONTRACT.md"))
        from(rootProject.file("docs/TESTER_GUIDE.md"))
        from(rootProject.file("docs/TESTER_GUIDE.az.md"))
    }
}

// The generic sidecar distribution (R15): `petek-<version>-any-jdk25.zip` with bin/petek, every jar and the documents;
// it runs on any platform that has JDK 25 on PATH. The platform bundles below need no JDK. Both run from any directory
// next to the site under test; the site's own build never depends on Pətək. Published by .github/workflows/release.yml.
distributions {
    main {
        distributionBaseName.set("petek")
        distributionClassifier.set("any-jdk25")
        contents { distributionDocuments() }
    }
}

// ---- Platform bundles (R15, Faza 12a): `petek-<version>-<platform>.tar.gz` (zip on Windows) ------------------------
// A bundle is bin/petek (a small shell launcher, petek.cmd on Windows), lib/ with the jars, runtime/ with a jlink image
// of the JDK modules the app needs, and the documents. Two things make it small: the runtime holds only the modules
// jdeps found plus locale, charset and EC crypto data, and of Playwright's driver-bundle jar (Node.js for five platforms,
// about 200 MB) only the platform's own Node.js is shipped, unpacked in driver/. Two things make it start fast: that
// unpacked driver, and lib/petek.aot, the JDK's ahead-of-time cache of the loaded classes (not on Windows).
// Platforms and Playwright's directory for each:
val bundlePlatforms =
    mapOf(
        "linux-x64" to "linux",
        "linux-arm64" to "linux-arm64",
        "mac-x64" to "mac",
        "mac-arm64" to "mac-arm64",
        "win-x64" to "win32_x64",
    )

fun hostPlatform(): String {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")
    return when {
        os.contains("win") -> "win-x64"
        os.contains("mac") -> if (arm) "mac-arm64" else "mac-x64"
        else -> if (arm) "linux-arm64" else "linux-x64"
    }
}

// -Ppetek.platform=<platform> chooses the Playwright driver and the archive name; the runtime is always built from the
// JDK that runs the build (jlink cannot cross-build without that platform's jmods), so a bundle is built on its own
// platform, as the release workflow's matrix does. The default is the host.
val bundlePlatform: String =
    providers
        .gradleProperty("petek.platform")
        .orElse(hostPlatform())
        .get()
        .also {
            require(it in bundlePlatforms) { "petek.platform must be one of ${bundlePlatforms.keys}, not '$it'" }
        }
val bundleDriverDirectory = bundlePlatforms.getValue(bundlePlatform)
val bundleName = "petek-${project.version}"
val bundleRoot = "$bundleName-$bundlePlatform"

// 2020-01-01T00:00:00Z.
val bundleFileTime = 1_577_836_800_000L

val runtimeJars = configurations.runtimeClasspath.map { it.filter { jar -> !jar.name.startsWith("driver-bundle-") } }
val driverBundleJar = configurations.runtimeClasspath.map { it.files.single { jar -> jar.name.startsWith("driver-bundle-") } }

val driverJar =
    configurations.runtimeClasspath.map {
        it.files.single { jar ->
            jar.name.startsWith("driver-") &&
                !jar.name.startsWith("driver-bundle-")
        }
    }

// Playwright's own layout of a ready driver (`playwright.cli.dir`): the platform's Node.js beside the package. From the
// jars it would be unpacked to a temporary directory at every start.
val playwrightDriver =
    tasks.register<Sync>("playwrightDriver") {
        description = "Playwright's driver for $bundlePlatform, unpacked."
        group = "distribution"
        val platform = "driver/$bundleDriverDirectory/"
        from(zipTree(driverBundleJar)) {
            include("$platform**")
            eachFile { path = path.removePrefix(platform) }
        }
        from(zipTree(driverJar)) {
            include("driver/package/**")
            eachFile { path = path.removePrefix("driver/") }
        }
        includeEmptyDirs = false
        into(layout.buildDirectory.dir("bundle/driver"))
    }

// The modules jdeps lists for the app's jars (sqlite-jdbc, Playwright, Ktor, logback, the SDK), plus what jdeps cannot
// see: every locale (dates and names in Azerbaijani), the extra charsets, EC certificates for TLS, and zip file systems.
val runtimeModules =
    listOf(
        "java.base",
        "java.desktop",
        "java.instrument",
        "java.naming",
        "jdk.naming.dns",
        "java.net.http",
        "java.sql",
        // The PostgreSQL driver of the `db` checks (jdeps: java.security.jgss for Kerberos sign-in to a database).
        "java.security.jgss",
        "jdk.management",
        "jdk.unsupported",
        "jdk.localedata",
        "jdk.crypto.ec",
        "jdk.charsets",
        "jdk.zipfs",
    )

val toolchainHome =
    javaToolchains
        .launcherFor {
            languageVersion.set(
                JavaLanguageVersion.of(
                    libs.versions.jdk
                        .get()
                        .toInt(),
                ),
            )
        }.map { it.metadata.installationPath.asFile }

val jlinkRuntime =
    tasks.register<Exec>("jlinkRuntime") {
        description = "A jlink image of the JDK modules Pətək needs, for the $bundlePlatform bundle."
        group = "distribution"
        val image = layout.buildDirectory.dir("bundle/runtime")
        val jdk = toolchainHome.get()
        // A JDK built as a linkable run-time image (JDK 24+, e.g. Temurin for Linux arm64) ships no jmods/ directory;
        // jlink then links from the JDK's own lib/modules, so the module path is given only when the directory exists.
        val jmods = jdk.resolve("jmods").takeIf { it.isDirectory }
        inputs.property("modules", runtimeModules)
        inputs.file(jdk.resolve("lib/modules"))
        jmods?.let { inputs.dir(it) }
        outputs.dir(image)
        executable = jdk.resolve("bin/jlink").path
        // jlink refuses an existing output directory.
        doFirst { image.get().asFile.deleteRecursively() }
        jmods?.let { args("--module-path", it.path) }
        args(
            "--add-modules",
            runtimeModules.joinToString(","),
            "--strip-debug",
            "--no-header-files",
            "--no-man-pages",
            "--compress",
            "zip-6",
            "--output",
            image.get().asFile.path,
        )
    }

// The layout every bundle archive shares; the launcher scripts stay executable.
fun CopySpec.bundleLayout() {
    into("bin") {
        from(file("src/bundle/bin"))
        if (bundlePlatform == "win-x64") exclude("petek") else exclude("petek.cmd")
        filePermissions { unix("rwxr-xr-x") }
    }
    into("lib") {
        from(tasks.jar)
        from(runtimeJars)
    }
    into("driver") {
        from(playwrightDriver) { exclude("node", "node.exe") }
        from(playwrightDriver) {
            include("node", "node.exe")
            filePermissions { unix("rwxr-xr-x") }
        }
    }
    // Gradle's archives do not keep the image's permission bits; the runtime's programs get them back explicitly.
    val runtimePrograms = listOf("bin/**", "lib/jspawnhelper", "lib/jexec")
    into("runtime") {
        from(jlinkRuntime) { exclude(runtimePrograms) }
        from(jlinkRuntime) {
            include(runtimePrograms)
            filePermissions { unix("rwxr-xr-x") }
        }
    }
    distributionDocuments()
}

// The bundle's tree as it will be extracted. The cache is only valid for jars of the same time and size, so every file
// gets one fixed time here, which the tar keeps.
val bundleTree =
    tasks.register<Sync>("bundleTree") {
        description = "The $bundlePlatform bundle's files, laid out as in its archive."
        group = "distribution"
        val tree = layout.buildDirectory.dir("bundle/tree")
        bundleLayout()
        into(tree)
        val time = bundleFileTime
        doLast {
            tree
                .get()
                .asFile
                .walkTopDown()
                .forEach { it.setLastModified(time) }
        }
    }

// One start of the bundle itself, planning its example campaign, writes the cache (JEP 514): it needs no browser and no
// site and loads what every command loads. Only on the platform the bundle is for: the cache belongs to its Java.
val aotCache =
    tasks.register<Exec>("aotCache") {
        description = "The ahead-of-time class cache of the $bundlePlatform bundle."
        group = "distribution"
        val tree = bundleTree.map { it.destinationDir }
        val work = layout.buildDirectory.dir("bundle/aot")
        val cache = work.map { it.file("petek.aot") }
        val host = hostPlatform()
        val wanted = bundlePlatform
        onlyIf("the bundle is for this machine") { wanted == host }
        inputs.files(bundleTree)
        outputs.file(cache)
        workingDir(work)
        commandLine(tree.get().resolve("bin/petek").path, "plan", tree.get().resolve("scenarios/contract-demo.yaml").path)
        environment("PETEK_OPTS", "-XX:AOTCacheOutput=${cache.get().asFile.path}")
        environment("PETEK_TARGET", "http://127.0.0.1:9")
        environment("PETEK_ORACLE", "none")
        // Options of the machine that builds are none of the bundle's.
        listOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS").forEach { environment.remove(it) }
        doFirst {
            work.get().asFile.deleteRecursively()
            work.get().asFile.mkdirs()
        }
    }

val bundleTar =
    tasks.register<Tar>("bundleTar") {
        description = "The $bundlePlatform bundle as petek-<version>-$bundlePlatform.tar.gz (a JDK is not needed)."
        group = "distribution"
        compression = Compression.GZIP
        archiveFileName.set("$bundleRoot.tar.gz")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        isPreserveFileTimestamps = true
        into(bundleRoot)
        useFileSystemPermissions()
        from(bundleTree)
        into("lib") { from(aotCache) }
    }

val bundleZip =
    tasks.register<Zip>("bundleZip") {
        description = "The $bundlePlatform bundle as petek-<version>-$bundlePlatform.zip (a JDK is not needed)."
        group = "distribution"
        archiveFileName.set("$bundleRoot.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        into(bundleRoot)
        useFileSystemPermissions()
        from(bundleTree)
    }

// `./gradlew :app:bundle` builds the archive for the host (tar.gz; zip on Windows, which has no tar permissions to
// keep); `-Ppetek.platform=` names another platform's Playwright driver, see above.
tasks.register("bundle") {
    description = "The platform bundle for $bundlePlatform: build/distributions/$bundleRoot.tar.gz or .zip."
    group = "distribution"
    dependsOn(if (bundlePlatform == "win-x64") bundleZip else bundleTar)
}

// `petek init` writes the project's .env from the repository's own template, so the two never drift apart; the
// version (gradle.properties) reaches the program through version.properties (PetekVersion).
tasks.processResources {
    from(rootProject.file(".env.example")) {
        into("az/petek/app/init")
        rename { "env.example" }
    }
    // The testing guide `petek init` puts into a project is the repository's own, for the same reason.
    from(rootProject.files("docs/TESTER_GUIDE.md", "docs/TESTER_GUIDE.az.md")) {
        into("az/petek/app/init")
        rename { it.replace("TESTER_GUIDE", "TESTING") }
    }
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("az/petek/app/version.properties") { expand("version" to version) }
}

// Every way of launching main (the run task, IntelliJ's run icon next to main(), run configurations) gets the JVM
// option that sqlite-jdbc, Playwright and JNA need on JDK 25; IntelliJ's icon creates its own JavaExec task.
tasks.withType<JavaExec>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // IntelliJ's run icon creates its own JavaExec task whose working directory would be app/; Pətək reads .env,
    // scenarios/ and writes evidence/ relative to the project root.
    workingDir = rootProject.projectDir
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    standardInput = System.`in`
}

// The panel and the contract demo end to end in real Chromium against the in-process fake target, with screenshots of
// every panel screen in build/panel-screenshots/ (tag "e2e", kept out of the fast build): ./gradlew :app:e2eTest
tasks.register<Test>("e2eTest") {
    description = "The web panel and the contract demo end to end against the fake target in real Chromium."
    group = "verification"
    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("e2e") }
    maxHeapSize = "3g"
    shouldRunAfter(tasks.test)
    // The contract demo end to end runs the repository's own campaign file.
    inputs.file(rootDir.resolve("scenarios/contract-demo.yaml")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// The owner's guarantee at any size (2026-10-01): the contract demo with N testers in real Chromium, every tester × step
// accounted for and every finding reported (tag "scale", heavy, never part of build or e2eTest):
// ./gradlew :app:scaleTest -Ppetek.scale.testers=30,50,100
tasks.register<Test>("scaleTest") {
    description = "Every tester of an N-tester run gets to every step and every finding is reported (real Chromium)."
    group = "verification"
    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("scale") }
    maxHeapSize = "6g"
    systemProperty("petek.scale.testers", providers.gradleProperty("petek.scale.testers").getOrElse("30,50,100"))
    inputs.property("petek.scale.testers", providers.gradleProperty("petek.scale.testers").getOrElse("30,50,100"))
    inputs.file(rootDir.resolve("scenarios/contract-demo.yaml")).withPathSensitivity(PathSensitivity.RELATIVE)
    testLogging { events("passed", "failed") }
}

// Kover instruments every Test task and its verification (part of `check`) runs them all; without this `build` would
// start Chromium for the panel end-to-end test.
kover {
    currentProject {
        instrumentation {
            disabledForTestTasks.add("e2eTest")
            disabledForTestTasks.add("scaleTest")
        }
    }
}
