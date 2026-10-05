plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21"
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

kotlin { jvmToolchain(17) }
