/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    `java-platform`
}

javaPlatform.allowDependencies()

dependencies {
    api(project(":core"))
    // A direct POM dependency brings in the local stack; importing the BOM manages its versions.
    api(project(":mvstore-api"))
    runtime(project(":mvstore"))
    constraints {
        api(project(":core"))
        api(project(":mvstore-api"))
        api(project(":mvstore"))
    }
}
