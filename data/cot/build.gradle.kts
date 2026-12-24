plugins {
    alias(libs.plugins.gcs.android.library)
    alias(libs.plugins.gcs.hilt)
}

android {
    namespace = "com.owindev.gcs.data.cot"
}

dependencies {
    implementation(projects.core.domain)
    implementation(projects.core.transport)
    implementation(libs.kotlinx.coroutines.core)
}
