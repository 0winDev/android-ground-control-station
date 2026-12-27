plugins {
    alias(libs.plugins.gcs.android.application)
}

android {
    namespace = "com.owindev.gcs"

    defaultConfig {
        applicationId = "com.owindev.gcs"
        versionCode = 1
        versionName = "0.0.0"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
}

dependencies {
    implementation(projects.core.designsystem)
    implementation(projects.core.domain)
    implementation(projects.data.cot)
    implementation(projects.data.route)
    implementation(projects.data.vehicle)
    implementation(projects.feature.hud)
    implementation(projects.feature.map)
    implementation(projects.feature.mission)
    implementation(projects.feature.recordings)
    implementation(projects.feature.settings)
    implementation(projects.feature.signing)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
}

// BackupRulesTest reads these rules directly: without them as an input, a cached result hides a changed rule.
tasks.withType<Test>().configureEach {
    inputs.dir("src/main/res/xml").withPathSensitivity(PathSensitivity.RELATIVE)
}
