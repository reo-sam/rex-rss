import java.time.Duration
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    // Listening (M7): the player and the media session for the lock screen, notification and headphones
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    // The listening service's smoke test on the computer (Robolectric), with Media3's test helpers
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.media3.testUtils)
    testImplementation(libs.androidx.media3.testUtilsRobolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Rex's fixed signing key lives in the private rex-rss-testdata repository, checked out into testdata/.
// With it, every APK is signed the same way and installs as an update. Without it (pull requests from
// forks), Gradle's throwaway debug key is used.
val rexSigning = rootProject.file("testdata/signing/signing.properties")
    .takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "io.github.reosam.rex.android"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "io.github.reosam.rex"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // Written here, not computed, so F-Droid can read them and build the same APK from a release tag.
        // main always holds the next release's version: raise both before releasing (0.4.2 is 402,
        // 0.5.0 is 500), and the release job checks that the tag matches. Test builds of main carry the
        // same code, so they install over the last release, and the release installs over them.
        versionCode = 700
        versionName = "0.7.0"
    }
    // F-Droid rejects Google's encrypted dependency list in an APK, and needs nothing but the code in it
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    signingConfigs {
        if (rexSigning != null) {
            create("rex") {
                storeFile = rootProject.file("testdata/signing/" + rexSigning.getProperty("storeFile"))
                storePassword = rexSigning.getProperty("storePassword")
                keyAlias = rexSigning.getProperty("keyAlias")
                keyPassword = rexSigning.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // 0.4.2-dev.<CI run>, so a test build says which run made it
            versionNameSuffix = "-dev" + (System.getenv("GITHUB_RUN_NUMBER")?.let { ".$it" } ?: "")
            // Shrunk like the release, so every test build also tests what R8 keeps and removes
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (rexSigning != null) signingConfig = signingConfigs.getByName("rex")
        }
        getByName("release") {
            // R8 takes out the library code Rex never calls: about 34 MB of code in 0.4.2
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // No git details in the APK, so F-Droid's build from the same tag comes out byte for byte the same
            vcsInfo { include = false }
            if (rexSigning != null) signingConfig = signingConfigs.getByName("rex")
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The listening service's test: each step logged, and a hang fails the build instead of holding CI
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(6))
    testLogging {
        events("started", "passed", "skipped", "failed", "standard_error")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}
