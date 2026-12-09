plugins {
    alias(libs.plugins.gcs.android.library)
    alias(libs.plugins.gcs.hilt)
    alias(libs.plugins.gcs.room)
}

android {
    namespace = "com.owindev.gcs.data.route"
}

dependencies {
    implementation(projects.core.domain)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.kluent.android)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
