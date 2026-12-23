import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
}

/** Writes docs/MANUAL.md into a Kotlin string, for the in-app Help screen. */
val generateManual = tasks.register("generateManual") {
    val source = rootProject.file("docs/MANUAL.md")
    val outDir = layout.buildDirectory.dir("generated/manual/kotlin")
    inputs.file(source)
    outputs.dir(outDir)
    doLast {
        val text = source.readText()
        val literal = buildString {
            append('"')
            for (c in text) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> {}
                else -> append(c)
            }
            append('"')
        }
        val file = outDir.get().file("io/github/reosam/rex/ui/ManualText.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "// Generated from docs/MANUAL.md by the generateManual task; edit that file instead.\n" +
                "package io.github.reosam.rex.ui\n\n" +
                "/** The manual in Markdown, as written in docs/MANUAL.md. */\n" +
                "const val MANUAL_MARKDOWN: String = $literal\n"
        )
    }
}

/** Writes M1's database schema (jvmTest's schema-v1.sql) into a Kotlin string for the iOS migration test. */
val generateTestSchemas = tasks.register("generateTestSchemas") {
    val source = file("src/jvmTest/resources/schema-v1.sql")
    val outDir = layout.buildDirectory.dir("generated/testSchemas/kotlin")
    inputs.file(source)
    outputs.dir(outDir)
    doLast {
        val text = source.readText()
        val literal = buildString {
            append('"')
            for (c in text) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> {}
                else -> append(c)
            }
            append('"')
        }
        val file = outDir.get().file("io/github/reosam/rex/data/TestSchemas.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "// Generated from shared/src/jvmTest/resources/schema-v1.sql by the generateTestSchemas task.\n" +
                "package io.github.reosam.rex.data\n\n" +
                "/** The database as M1 (schema version 1) created it. */\n" +
                "const val SCHEMA_V1: String = $literal\n"
        )
    }
}

/** Whether to build for iPhone: on a Mac, or when asked with -Prex.ios. */
val buildIos = System.getProperty("os.name").startsWith("Mac") || providers.gradleProperty("rex.ios").isPresent

kotlin {
    jvm()

    android {
        namespace = "io.github.reosam.rex.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
        withHostTest {}
    }

    // iPhone (M6), declared only on a Mac (or with -Prex.ios), so Android and desktop builds elsewhere,
    // F-Droid's among them, never fetch the iPhone toolchain. The framework is what the Xcode app (iosApp)
    // links; static, so the app also links SQLite itself.
    if (buildIos) {
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "Shared"
                isStatic = true
            }
        }
    }

    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        // The Help screen's text, generated from docs/MANUAL.md so the repo and the app share one copy
        commonMain { kotlin.srcDir(generateManual) }
        // Code both JVM platforms share and the common code can't hold (Java libraries): one directory
        // compiled into each, rather than the same file twice
        androidMain { kotlin.srcDir("src/jvmShared/kotlin") }
        jvmMain { kotlin.srcDir("src/jvmShared/kotlin") }
        // The same for the iPhone and the desktop, which both draw with Skia: decoding pictures
        jvmMain { kotlin.srcDir("src/skiaShared/kotlin") }
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.compose.ui)
            api(libs.kotlinx.coroutines.core)
            // HTML and XML in common code: the reader's cleaning and rewriting, feeds, OPML files
            implementation(libs.ksoup)
            implementation(libs.fleeksoft.charset)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.sqldelight.coroutines)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            api(libs.sqldelight.androidDriver)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.webkit)
            // SVG images in the image viewer (Android draws every other format itself)
            implementation(libs.androidsvg)
            implementation(libs.readability4j)
            implementation(libs.jsoup)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            api(libs.sqldelight.sqliteDriver)
            // SVG images in the reader and the viewer, with their words and styles, which Skia's own SVG leaves out
            implementation(libs.jsvg)
            implementation(libs.readability4j)
            implementation(libs.jsoup)
        }
        if (buildIos) {
            // M1's schema for the iOS migration test, from the file the JVM's migration test reads
            iosTest { kotlin.srcDir(generateTestSchemas) }
            iosMain { kotlin.srcDir("src/skiaShared/kotlin") }
            iosMain.dependencies {
                implementation(libs.ktor.client.darwin)
                implementation(libs.sqldelight.nativeDriver)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        jvmTest.dependencies {
            implementation(libs.compose.uiTest)
        }
        // The common tests' database on the computer, where Android's own SQLite isn't
        getByName("androidHostTest").dependencies {
            implementation(libs.sqldelight.sqliteDriver)
        }
    }
}

// The desktop's fonts travel with their licences, from the one copy the Android app keeps
tasks.named<ProcessResources>("jvmProcessResources") {
    from(rootProject.file("androidApp/src/main/assets/fonts")) {
        include("*-OFL.txt")
        into("fonts")
    }
}

sqldelight {
    databases {
        create("RexDatabase") {
            packageName.set("io.github.reosam.rex.db")
            // Android 10 ships SQLite 3.22: no window functions, no NULLS LAST
            dialect("app.cash.sqldelight:sqlite-3-18-dialect:${libs.versions.sqldelight.get()}")
        }
    }
}

// The iOS tests run on the simulator CI picks (REX_IOS_SIMULATOR, a device id), or Kotlin's default one. They
// need no started iPhone, all but one: the file coordinator, which ChosenFolderTest writes through, uses services
// of a running iOS. So CI runs that class by itself once it has started the simulator (REX_IOS_STARTED=true),
// and the rest before, when nothing else keeps the machine busy and the timed tests measure Rex alone.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    providers.environmentVariable("REX_IOS_SIMULATOR").orNull?.let {
        device.set(it)
        val started = providers.environmentVariable("REX_IOS_STARTED").orNull == "true"
        standalone.set(!started)
        val needsStarted = "io.github.reosam.rex.data.ChosenFolderTest"
        if (started) filter.includeTestsMatching(needsStarted) else filter.excludeTestsMatching(needsStarted)
    }
}

// The tests over real posts run only when the test server or test data is there (CI's test-server job)
tasks.withType<Test>().configureEach {
    listOf("REX_TEST_SERVER", "REX_TEST_USER", "REX_TEST_PASSWORD", "REX_TEST_FEEDS", "REX_TEST_FEED_SERVER",
        "REX_TEST_EXPORT", "REX_SNAPSHOT", "REX_SNAPSHOT_DIR").forEach { name ->
        System.getenv(name)?.let { environment(name, it) }
    }
    // The output snapshot holds every real post twice over (from the server and from the export)
    maxHeapSize = "2g"
    // Writing or comparing the output snapshot always runs the test again
    if (System.getenv("REX_SNAPSHOT") != null) outputs.upToDateWhen { false }
}

// A failing test prints its message, not only the line it failed at
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
