plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-library`
}

dependencies {
    api(project(":objectio"))
    api(libs.jakartaTransaction)

    testImplementation(project(":store"))
    testImplementation(libs.narayanaJta)
    testImplementation(libs.weldSe)
    testImplementation(kotlin("test"))
}
