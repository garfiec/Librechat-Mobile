plugins {
    id("librechat.kmp.feature.ui")
}

android {
    testOptions {
        // The Robolectric Compose tests need the merged manifest (ui-test-manifest's activity) and
        // the Compose resources on the host-JVM unit-test classpath.
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.coil3.compose)
            implementation(libs.lifecycle.runtime.compose.kmp)
            implementation(libs.kotlinx.serialization.json)
        }
        named("androidUnitTest").dependencies {
            implementation(libs.robolectric)
            implementation(libs.compose.ui.test)
            implementation(libs.compose.ui.test.manifest)
        }
    }
}
