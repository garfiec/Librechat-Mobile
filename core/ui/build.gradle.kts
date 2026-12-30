plugins {
    id("librechat.kmp.library")
    id("librechat.kmp.compose")
    id("librechat.kmp.web")
}

android {
    namespace = "com.garfiec.librechat.core.ui"
    testOptions {
        // The Robolectric Compose tests need the merged manifest (ui-test-manifest's activity) and
        // the Compose resources on the host-JVM unit-test classpath.
        unitTests.isIncludeAndroidResources = true
    }
}

// Compose Resources generates its accessors `internal` by default, which is why strings for shared
// components used to be copied into each consuming feature module — and why four gateway-header
// warnings drifted into saying different things about the same failure. This module owns components
// that two features render, so its strings have to be reachable from both.
compose.resources {
    publicResClass = true
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:model"))
            implementation(project(":core:common"))
            implementation(libs.coil3.compose)
            implementation(libs.coil3.network.ktor)
            implementation(libs.zoomimage.compose.coil3.core)
            implementation(libs.material.kolor)
            implementation(libs.compose.ui.backhandler)
            implementation(libs.kyant.backdrop)
            // LifecycleResumeEffect / currentStateAsState for the app-wide time ticker.
            implementation(libs.lifecycle.runtime.compose.kmp)
            // The share sheet's QR code.
            implementation(libs.qrose)
            // The admin's pinned search providers in the served `webSearch` config.
            implementation(libs.kotlinx.serialization.json)
        }
        androidMain.dependencies {
            // Activity-result launchers: the gallery-save permission request (API < 29) and
            // TextFileSaver's Storage Access Framework picker.
            implementation(libs.activity.compose)
            implementation(libs.kermit)
        }
        iosMain.dependencies {
            implementation(libs.kermit)
        }
        iosTest.dependencies {
            implementation(libs.compose.multiplatform.ui.test)
        }
        getByName("androidUnitTest").dependencies {
            // Compose UI tests on the JVM (Robolectric), for behaviour that CI must run.
            implementation(libs.robolectric)
            implementation(libs.compose.ui.test)
            implementation(libs.compose.ui.test.manifest)
        }
        named("androidInstrumentedTest").dependencies {
            implementation(libs.junit)
            implementation(libs.android.test.runner)
            implementation(libs.android.test.ext.junit)
            implementation(libs.compose.ui.test)
            implementation(libs.compose.ui.test.manifest)
            // Pin espresso ≥3.7.0: the 3.5.x pulled in transitively by ui-test-junit4 injects
            // input via InputManager.getInstance, which no longer exists on API 36+.
            implementation(libs.espresso.core)
        }
    }
}
