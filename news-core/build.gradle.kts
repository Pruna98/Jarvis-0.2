
plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Compile with the available JDK but emit Java 17 bytecode.
// A hard `jvmToolchain(17)` fails on machines where no JDK 17 installation is present.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
}
