plugins {
    id("librechat.kmp.feature.ui")
}

kotlin {
    sourceSets {
        getByName("androidUnitTest").dependencies {
            implementation(libs.robolectric)
        }
    }
}
