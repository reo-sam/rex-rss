import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

compose.desktop {
    application {
        mainClass = "io.github.reosam.rex.desktop.MainKt"

        nativeDistributions {
            // No .dmg: Rex isn't built for macOS
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            packageName = "Rex"
            // A release takes its tag's version (v0.1.0 → 0.1.0), the same as the APK. Other CI builds are
            // 0.1.<run>, so each test installer upgrades the one before it; Windows Installer allows at most
            // 65535 in the third part. (Test builds before 0.1 were numbered 1.0.<run>.)
            packageVersion = System.getenv("REX_RELEASE")?.removePrefix("v")?.takeIf { Regex("""\d+\.\d+\.\d+""").matches(it) }
                ?: "0.1.${System.getenv("REX_VERSION_CODE")?.toIntOrNull()?.coerceIn(0, 65535) ?: 0}"
            description = "A calm feed reader, on its own or with Miniflux"
            vendor = "Rex RSS"
            // From suggestRuntimeModules, plus elliptic-curve TLS for https servers
            modules("java.instrument", "java.management", "java.net.http", "java.sql", "jdk.unsupported", "jdk.crypto.ec")

            windows {
                // Unsigned. Installs for the current user only, so no administrator prompt.
                perUserInstall = true
                dirChooser = false
                menu = true
                menuGroup = "Rex"
                shortcut = true
                // Never change this: it is how Windows knows a new .msi replaces the installed Rex.
                upgradeUuid = "0cc3c6e4-de5e-4f7b-b06c-c8c69575f9c7"
                iconFile.set(project.file("icons/rex.ico"))
            }
            linux {
                packageName = "rex"
                shortcut = true
                menuGroup = "Network;News"
                iconFile.set(project.file("icons/rex.png"))
            }
        }
    }
}
