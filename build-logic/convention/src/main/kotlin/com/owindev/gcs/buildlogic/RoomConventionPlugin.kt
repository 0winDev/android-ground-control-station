package com.owindev.gcs.buildlogic

import androidx.room3.gradle.RoomExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

/** Room 3 with KSP and its schema exported to `schemas/` for review and migration tests (ADR 0011). */
class RoomConventionPlugin : Plugin<Project> {

    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.google.devtools.ksp")
            pluginManager.apply("androidx.room3")
            extensions.configure<RoomExtension> {
                schemaDirectory(layout.projectDirectory.dir(SCHEMA_DIRECTORY))
            }
            dependencies {
                "implementation"(libs.library("room3-runtime"))
                "ksp"(libs.library("room3-compiler"))
            }
        }
    }
}

private const val SCHEMA_DIRECTORY = "schemas"
