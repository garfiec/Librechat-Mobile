object BuildConstants {
    const val JVM_TOOLCHAIN_VERSION = 21
    const val COMPILE_SDK = 37

    // Compose 1.13 AARs require API 37.1 (checkAarMetadata fails on 37.0).
    const val COMPILE_SDK_MINOR = 1
    const val MIN_SDK = 26
    const val TARGET_SDK = 36
}
