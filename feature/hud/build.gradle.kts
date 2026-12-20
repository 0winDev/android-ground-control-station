plugins {
    alias(libs.plugins.gcs.android.feature)
}

android {
    namespace = "com.owindev.gcs.feature.hud"
}

dependencies {
    implementation(libs.androidx.activity.compose)
}

// SpanishLevelWordsTest and SigningWordsTest read these files directly: without them as inputs, a cached result hides a
// changed word.
tasks.withType<Test>().configureEach {
    inputs.files(
        "src/main/res/values/strings.xml",
        "src/main/res/values-es/strings.xml",
        "src/main/kotlin/com/owindev/gcs/feature/hud/HudLinkSecurity.kt",
        "src/main/kotlin/com/owindev/gcs/feature/hud/SecurityLine.kt",
    ).withPathSensitivity(PathSensitivity.RELATIVE)
}
