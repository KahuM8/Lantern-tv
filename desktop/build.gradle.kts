import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

// Everything in app/ that is plain Kotlin (catalogs, addons, stream grouping, watch rules and the
// view models that only use them) is compiled straight from the Android app's folder, so both
// apps behave the same. Only the screens, the player and storage are written for the desktop.
val shared = listOf(
    "app/lantern/tv/domain/**",
    "app/lantern/tv/data/addon/**",
    "app/lantern/tv/data/net/**",
    "app/lantern/tv/data/demo/**",
    "app/lantern/tv/data/jikan/**",
    "app/lantern/tv/data/tmdb/**",
    "app/lantern/tv/data/CatalogHub.kt",
    "app/lantern/tv/data/db/Stores.kt",
    "app/lantern/tv/ui/browse/BrowseViewModel.kt",
    "app/lantern/tv/ui/detail/DetailViewModel.kt",
    "app/lantern/tv/ui/music/MusicViewModel.kt",
)
val desktopOnly = listOf(
    "app/lantern/tv/desktop/**",
    "app/lantern/tv/data/db/DesktopDatabase.kt",
    "app/lantern/tv/player/MusicPlayRequest.kt",
)

sourceSets {
    main {
        kotlin {
            srcDir("../app/src/main/java")
            include(shared + desktopOnly)
        }
        resources.srcDir("icons")
    }
    test {
        // The Android app's unit tests are plain JUnit, so they run here too.
        kotlin.srcDir("../app/src/test/java")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
            "kotlinx.coroutines.FlowPreview",
        )
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3.desktop)
    implementation(libs.lifecycle.viewmodel.compose.multiplatform)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.vlcj)

    testImplementation(libs.junit)
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(compose.desktop.currentOs)
}

tasks.test {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

val appVersion = providers.gradleProperty("lanternVersion").orElse("1.0.0")

compose.desktop {
    application {
        mainClass = "app.lantern.tv.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Lantern"
            packageVersion = appVersion.get()
            description = "Ad-free catalog browser and video player"
            vendor = "Lantern"
            // A trimmed Java runtime sometimes misses a module that OkHttp or VLC needs at runtime.
            includeAllModules = true

            windows {
                iconFile.set(project.file("icons/lantern.ico"))
                menuGroup = "Lantern"
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Never change this: it's how Windows knows a new installer upgrades the old one.
                upgradeUuid = "6b1f3c52-8d7e-4f0a-9a52-3c1e2f7d9b41"
            }
        }
    }
}
