object BuildConstants {
    const val JVM_TOOLCHAIN_VERSION = 21
    const val COMPILE_SDK = 37

    // backdrop 2.0.2 AARs require API 37.2 (checkAarMetadata fails below it).
    const val COMPILE_SDK_MINOR = 2
    const val MIN_SDK = 26
    const val TARGET_SDK = 36
}
