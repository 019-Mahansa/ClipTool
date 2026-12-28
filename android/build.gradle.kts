plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("com.chaquo.python") version "17.2.0" apply false
}

// ABI flavors produce one APK per architecture (arm64 / armv7).  Keep the
// familiar aggregate commands working from the android/ directory.
tasks.register("testDebugUnitTest") {
    group = "verification"
    dependsOn(":app:testArm64DebugUnitTest", ":app:testArmv7DebugUnitTest")
}

tasks.register("assembleDebug") {
    group = "build"
    dependsOn(":app:assembleArm64Debug", ":app:assembleArmv7Debug")
}

tasks.register("assembleRelease") {
    group = "build"
    dependsOn(":app:assembleArm64Release", ":app:assembleArmv7Release")
}
