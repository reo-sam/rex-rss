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
        // Each CI run gets a higher number, so a newer APK always installs over an older one
        versionCode = System.getenv("REX_VERSION_CODE")?.toIntOrNull() ?: 1
        // The release tag without its "v" (0.1.0) on a release, otherwise 0.1.0-dev.<run>
        versionName = System.getenv("REX_VERSION_NAME") ?: "0.1.0-dev"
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
            if (rexSigning != null) signingConfig = signingConfigs.getByName("rex")
        }
        getByName("release") {
            isMinifyEnabled = false
            if (rexSigning != null) signingConfig = signingConfigs.getByName("rex")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}
