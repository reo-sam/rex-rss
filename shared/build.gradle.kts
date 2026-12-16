import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
}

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

    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        // Code both JVM platforms share and the common code can't hold (Java libraries): one directory
        // compiled into each, rather than the same file twice
        androidMain { kotlin.srcDir("src/jvmShared/kotlin") }
        jvmMain { kotlin.srcDir("src/jvmShared/kotlin") }
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.compose.ui)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.sqldelight.coroutines)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            api(libs.sqldelight.androidDriver)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.webkit)
            implementation(libs.readability4j)
            implementation(libs.jsoup)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            api(libs.sqldelight.sqliteDriver)
            implementation(libs.readability4j)
            implementation(libs.jsoup)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        jvmTest.dependencies {
            implementation(libs.compose.uiTest)
        }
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

// The sync integration test runs only when the test server is up (CI's test-server job)
tasks.withType<Test>().configureEach {
    listOf("REX_TEST_SERVER", "REX_TEST_USER", "REX_TEST_PASSWORD").forEach { name ->
        System.getenv(name)?.let { environment(name, it) }
    }
}
