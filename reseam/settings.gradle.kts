// SPDX-FileCopyrightText: 2026 InstaEclipse contributors
// SPDX-License-Identifier: AGPL-3.0-or-later

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://git.reseam.app/api/packages/reseam/maven") {
            mavenContent { includeGroupAndSubgroups("app.reseam") }
        }
    }
    (System.getenv("RESEAM_WORKSPACE") ?: providers.gradleProperty("reseam.workspace").orNull)
        ?.takeIf { it.isNotBlank() }
        ?.let { includeBuild(it) }
}

plugins {
    // Keep in sync with the reseam CLI on PATH.
    id("app.reseam.workspace") version "1.4.1"
}

rootProject.name = "instaeclipse"
