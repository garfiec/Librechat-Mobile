plugins {
    id("librechat.kmp.feature.ui")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // The fixed-chat run review draws chat's tool approval panel and keeps its drafts.
            api(project(":feature:chat:ui"))
            // The background sign-in page and its failure dialog.
            implementation(project(":feature:settings:ui"))
        }
    }
}
