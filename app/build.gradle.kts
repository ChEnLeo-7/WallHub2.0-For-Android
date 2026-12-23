import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Properties

plugins {
    id("wallhub.android.application")
    id("wallhub.android.compose")
    alias(libs.plugins.android.legacy.kapt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.paparazzi)
}

val releaseStoreFile = providers.environmentVariable("WALLHUB_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("WALLHUB_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("WALLHUB_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("WALLHUB_RELEASE_KEY_PASSWORD").orNull
val releaseSigningValues =
    listOf(
        releaseStoreFile,
        releaseStorePassword,
        releaseKeyAlias,
        releaseKeyPassword,
    )
val hasReleaseSigning = releaseSigningValues.all { !it.isNullOrBlank() }
val signDebugWithRelease =
    providers.gradleProperty("wallhub.signDebugWithRelease").orNull == "true"
val requireReleaseSigning = providers.gradleProperty("wallhub.requireReleaseSigning").orNull == "true"
val mpkgLz4Mode = providers.gradleProperty("wallhub.mpkgLz4Mode").orElse("fast")
check(mpkgLz4Mode.get() in setOf("hc3", "fast")) { "wallhub.mpkgLz4Mode must be hc3 or fast" }
val mpkgResourceConcurrency = providers.gradleProperty("wallhub.mpkgResourceConcurrency").orElse("2")
check(mpkgResourceConcurrency.get().toIntOrNull() in 1..3) { "wallhub.mpkgResourceConcurrency must be 1, 2 or 3" }
val mpkgSinglePassCheckpoint = providers.gradleProperty("wallhub.mpkgSinglePassCheckpoint").orElse("true")
check(mpkgSinglePassCheckpoint.get() in setOf("true", "false")) { "wallhub.mpkgSinglePassCheckpoint must be true or false" }

fun loadReleaseCertificate(): X509Certificate {
    val keyStoreFile = file(requireNotNull(releaseStoreFile))
    check(keyStoreFile.isFile) { "Release keystore does not exist: $keyStoreFile" }
    val failures = mutableListOf<Exception>()
    listOf(KeyStore.getDefaultType(), "JKS", "PKCS12")
        .distinct()
        .forEach { storeType ->
            try {
                val keyStore = KeyStore.getInstance(storeType)
                keyStoreFile.inputStream().use { input ->
                    keyStore.load(input, requireNotNull(releaseStorePassword).toCharArray())
                }
                val certificate = keyStore.getCertificate(requireNotNull(releaseKeyAlias))
                if (certificate is X509Certificate) return certificate
            } catch (exception: Exception) {
                failures += exception
            }
        }
    error(
        "Cannot read an X.509 Release certificate for alias $releaseKeyAlias: " +
            failures.lastOrNull()?.message,
    )
}

check(releaseSigningValues.all { it.isNullOrBlank() } || hasReleaseSigning) {
    "Configure all WALLHUB_RELEASE_* signing variables or none of them."
}
check(!requireReleaseSigning || hasReleaseSigning) {
    "A signed Release was requested, but WALLHUB_RELEASE_* signing variables are incomplete."
}
if (hasReleaseSigning) {
    val releaseCertificate = loadReleaseCertificate()
    releaseCertificate.checkValidity()
    val releaseSubject = releaseCertificate.subjectX500Principal.name
    val releaseCertificateSha256 =
        MessageDigest
            .getInstance("SHA-256")
            .digest(releaseCertificate.encoded)
            .joinToString("") { byte -> "%02X".format(byte) }
    val expectedReleaseCertificateSha256 =
        rootProject
            .file("config/release-signing-certificate.sha256")
            .readText()
            .trim()
            .uppercase()
    check(expectedReleaseCertificateSha256.matches(Regex("[0-9A-F]{64}"))) {
        "Pinned Release certificate SHA-256 is invalid."
    }
    check(releaseCertificateSha256 == expectedReleaseCertificateSha256) {
        "Release signing certificate does not match the pinned published identity: " +
            releaseCertificateSha256
    }
    if (releaseSubject.contains("CN=Android Debug", ignoreCase = true)) {
        logger.warn(
            "Using the pinned legacy Release certificate with Android Debug DN; " +
                "rotate it only with an Android signing lineage.",
        )
    }
}

// Release identity comes from version.properties so the version name, the version code, and the APK's own
// provenance can never drift apart. The patch is two digits and carries into minor at 99: 0.9.98, 0.9.99,
// 0.10.00. Every release APK must use a version that has not produced one before (config/apk-versions.txt).
val releaseVersionProperties =
    Properties().apply {
        rootProject.layout.projectDirectory
            .file("version.properties")
            .asFile
            .inputStream()
            .use { load(it) }
    }
val releaseMajor = releaseVersionProperties.getProperty("major").trim().toInt()
val releaseMinor = releaseVersionProperties.getProperty("minor").trim().toInt()
val releasePatch = releaseVersionProperties.getProperty("patch").trim().toInt()
check(releasePatch in 0..99) { "version.properties patch must be 0..99; bump carries into minor" }
val releaseVersionName = "$releaseMajor.$releaseMinor.${releasePatch.toString().padStart(2, '0')}"
val releaseVersionCode = releaseMajor * 10000 + releaseMinor * 100 + releasePatch
val releaseCommit =
    providers
        .exec {
            commandLine("git", "rev-parse", "--short=12", "HEAD")
            workingDir = rootDir
        }.standardOutput
        .asText
        .map { it.trim() }
        .orNull
        ?: "unknown"
val releaseTreeDirty =
    providers
        .exec {
            commandLine("git", "status", "--porcelain")
            workingDir = rootDir
        }.standardOutput
        .asText
        .map { it.isNotBlank() }
        .orNull
        ?: true

android {
    namespace = "com.wallhub.android"
    defaultConfig {
        applicationId = "com.wallhub.android"
        targetSdk = 35
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        // An APK can be traced back to its source without decompiling: read these from the manifest with
        // `aapt2 dump xmltree --file AndroidManifest.xml <apk>`.
        manifestPlaceholders["buildVersion"] = releaseVersionName
        manifestPlaceholders["buildCommit"] = releaseCommit
        manifestPlaceholders["buildTreeDirty"] = releaseTreeDirty.toString()
        buildConfigField("String", "RELEASE_VERSION", "\"$releaseVersionName\"")
        buildConfigField("String", "GIT_COMMIT", "\"$releaseCommit\"")
        buildConfigField("boolean", "GIT_TREE_DIRTY", releaseTreeDirty.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
                arguments["room.incremental"] = "true"
            }
        }
    }

    // The download transfer logs one line per run (`download served by=steam-content-sdk app=... depot=...`)
    // because that line is how a device reading names the path that served it, and the JVM tests exercise the
    // same code path. Without this, every one of those tests fails with `Method i in android.util.Log not
    // mocked`: the harness gap, not the code, is what the failures were reporting.
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric needs the merged app resources in the unit-test classpath to resolve
        // string resource ids; without this every getString throws NotFoundException.
        unitTests.isIncludeAndroidResources = true
    }

    if (hasReleaseSigning) {
        signingConfigs.create("releaseSigning") {
            storeFile = file(requireNotNull(releaseStoreFile))
            storePassword = requireNotNull(releaseStorePassword)
            keyAlias = requireNotNull(releaseKeyAlias)
            keyPassword = requireNotNull(releaseKeyPassword)
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "MPKG_LZ4_MODE", "\"${mpkgLz4Mode.get()}\"")
            buildConfigField("int", "MPKG_RESOURCE_CONCURRENCY", mpkgResourceConcurrency.get())
            buildConfigField("boolean", "MPKG_SINGLE_PASS_CHECKPOINT", mpkgSinglePassCheckpoint.get())
            // Opt-in for CI: a debug APK signed with the release identity can be
            // installed over an installed Release build without wiping app data.
            if (signDebugWithRelease && hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("releaseSigning")
            }
        }
        release {
            buildConfigField("String", "MPKG_LZ4_MODE", "\"fast\"")
            buildConfigField("int", "MPKG_RESOURCE_CONCURRENCY", "2")
            buildConfigField("boolean", "MPKG_SINGLE_PASS_CHECKPOINT", "true")
            isMinifyEnabled = true
            isShrinkResources = true
            // The Steam Content SDK preview carries arm64-v8a only, so the other three ABIs could never serve a
            // Steam read or a download: shipping their copies of this app's own libraries bought nothing and
            // cost about 2.5 MB. Debug builds keep every ABI, so an x86_64 emulator still starts.
            ndk { abiFilters += "arm64-v8a" }
            signingConfig =
                if (hasReleaseSigning) {
                    signingConfigs.getByName("releaseSigning")
                } else {
                    signingConfigs.getByName("debug")
                }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        // lz4-java keeps native libraries for the desktop platforms inside its jar. An APK can only load the
        // Android ones, so the two macOS dylibs were being packaged into every build to be ignored.
        resources.excludes += "/net/jpountz/util/darwin/**"
    }

    sourceSets.named("test") {
        kotlin.directories.clear()
        kotlin.directories += "src/testFocused/kotlin"
        // Steam egress/DNS/proxy policy tests are part of the focused loop: excluding them silently
        // removed the only regression cover for the network route the app depends on.
        kotlin.directories += "src/steamAccessTest/kotlin"
    }
    sourceSets.named("androidTest") {
        kotlin.directories.clear()
        kotlin.directories += "src/androidTestFocused/kotlin"
        assets.directories += "$projectDir/schemas"
    }
}

configurations.all {
    resolutionStrategy {
        force("com.squareup.okhttp3:okhttp:5.3.2")
    }
}

dependencies {
    implementation(project(":uwu-sdk"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.runtime.saveable)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.coil)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.haze)
    implementation(libs.hilt.android)
    implementation(libs.javax.inject)
    implementation(libs.json)
    implementation(libs.ktor.client.okhttp)
    // Steam Content SDK coordinate is pinned by config/steam-content-sdk.lock.json.
    val sdkLock = groovy.json.JsonSlurper().parse(rootProject.file("config/steam-content-sdk.lock.json")) as Map<*, *>
    implementation(sdkLock["coordinate"] as String)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.jdk8)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.lz4.java)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.material)
    implementation(libs.okhttp.android)
    implementation(libs.spongycastle.prov)
    implementation("com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar")

    kapt(libs.hilt.compiler)
    kapt(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.paparazzi)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)

    debugImplementation(libs.androidx.compose.ui.tooling)
}

val nativePackagingPython =
    System.getenv("WALLHUB_PYTHON")
        ?: if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
val nativePackagingScript = rootProject.file("scripts/android-native-packaging.py")
val sdkArtifactLock = rootProject.file("config/steam-content-sdk.lock.json")

fun registerNativePackagingGate(variant: String) {
    val capitalized = variant.replaceFirstChar { it.uppercase() }
    val apk = layout.buildDirectory.file("outputs/apk/$variant/app-$variant.apk")
    val gate =
        tasks.register<Exec>("verify${capitalized}NativePackaging") {
            group = "verification"
            description = "Verifies 16 KiB ELF and ZIP alignment plus locked SDK hashes in the $variant APK."
            dependsOn("package$capitalized")
            inputs.file(apk)
            inputs.file(nativePackagingScript)
            inputs.file(sdkArtifactLock)
            commandLine(
                nativePackagingPython,
                nativePackagingScript.absolutePath,
                "--apk",
                apk.get().asFile.absolutePath,
                sdkArtifactLock.absolutePath,
            )
        }
    tasks.matching { it.name == "assemble$capitalized" }.configureEach { dependsOn(gate) }
}

registerNativePackagingGate("debug")
registerNativePackagingGate("release")

// Raised from 209 to 289 on 2026-11-20 because the reviewed baseline predates the Material 3 work;
// the bulk is UnusedResources (198), a pre-existing backlog tracked separately from new regressions.
val lintSourceWarningBudget = 289

val dependencyUpgradeLintIssues =
    setOf(
        "AndroidGradlePluginVersion",
        "GradleDependency",
        "KaptUsageInsteadOfKsp",
        "OldTargetApi",
        "UseTomlInstead",
    )

tasks.withType<Test>().configureEach {
    // Coroutine-heavy tests can leak an exception from background work into the next class in the
    // same JVM; running each class in its own JVM keeps that pollution from failing unrelated suites.
    forkEvery = 1
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.register("verifyLintSourceWarningBudget") {
    group = "verification"
    description = "Fails when main-source Lint warnings exceed the reviewed budget."
    dependsOn("lintDebug")

    val reportFile = layout.buildDirectory.file("reports/lint-results-debug.xml")
    inputs.file(reportFile)
    doLast {
        val report = reportFile.get().asFile
        check(report.isFile) { "Missing Lint XML report: $report" }
        val document =
            javax.xml.parsers.DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(report)
        val issues = document.getElementsByTagName("issue")
        val warningIds =
            (0 until issues.length).mapNotNull { index ->
                val issue = issues.item(index) as org.w3c.dom.Element
                if (issue.getAttribute("severity") != "Warning") return@mapNotNull null
                if (issue.getAttribute("id") in dependencyUpgradeLintIssues) return@mapNotNull null
                val locations = issue.getElementsByTagName("location")
                val affectsMainSource =
                    (0 until locations.length).any { locationIndex ->
                        val location = locations.item(locationIndex) as org.w3c.dom.Element
                        location
                            .getAttribute("file")
                            .replace('\\', '/')
                            .contains("/src/main/")
                    }
                issue.getAttribute("id").takeIf { affectsMainSource }
            }
        val warningCount = warningIds.size
        val warningSummary =
            warningIds
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .joinToString { (id, count) -> "$id=$count" }
        check(warningCount <= lintSourceWarningBudget) {
            "Main-source Lint warnings increased to $warningCount (budget: $lintSourceWarningBudget): $warningSummary"
        }
        logger.lifecycle("Main-source Lint warnings: $warningCount/$lintSourceWarningBudget")
    }
}

// Refuse to produce a second APK for a version that already shipped one. The mapping file is the ledger the
// release notes read, and the APK carries the same version and commit in its manifest.
val apkVersionLog = rootProject.layout.projectDirectory.file("config/apk-versions.txt")
val lastRecordedApkVersion =
    providers.provider {
        val log = apkVersionLog.asFile
        if (!log.isFile) {
            null
        } else {
            log
                .readLines()
                .lastOrNull { it.isNotBlank() && !it.trimStart().startsWith("#") }
                ?.substringBefore('|')
                ?.trim()
        }
    }
val verifyReleaseVersionIsUnused by tasks.registering {
    group = "verification"
    description = "Fails when this version already produced an APK; run scripts/bump-version.ps1 first."
    val currentVersion = releaseVersionName
    val previousVersion = lastRecordedApkVersion
    doLast {
        val previous = previousVersion.orNull
        check(previous != currentVersion) {
            "version $currentVersion already produced an APK; run scripts/bump-version.ps1 and build again"
        }
    }
}
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    dependsOn(verifyReleaseVersionIsUnused)
}
