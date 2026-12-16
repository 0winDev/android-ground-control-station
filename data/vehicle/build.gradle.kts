plugins {
    alias(libs.plugins.gcs.android.library)
    alias(libs.plugins.gcs.hilt)
}

android {
    namespace = "com.owindev.gcs.data.vehicle"
}

dependencies {
    implementation(projects.core.domain)
    implementation(projects.core.mavlink)
    implementation(projects.core.transport)
    implementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.kluent.android)
}
