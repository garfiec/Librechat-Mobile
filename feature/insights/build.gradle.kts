plugins {
    id("librechat.kmp.feature")
}

android {
    namespace = "com.garfiec.librechat.feature.insights"
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":feature:insights:ui"))
            implementation(libs.kotlinx.serialization.json)
        }
    }
}
