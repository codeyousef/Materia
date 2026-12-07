plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
        }
    }

    js(IR) {
        browser {
            commonWebpackConfig {
                outputFileName = "optics-demos.js"
                devServer = devServer?.copy(
                    open = false,
                    port = 8085
                )
            }
            binaries.executable()
            testTask {
                enabled = false
            }
        }
        nodejs {
            testTask {
                enabled = false
            }
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(project(":"))
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        val commonTest by getting {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        val jvmMain by getting {
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        val jvmTest by getting {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        val jsMain by getting {
            dependencies {
                implementation(libs.kotlinx.browser)
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        val jsTest by getting {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }
    }
}

tasks.register("runJs") {
    group = "run"
    description = "Run the Materia Optics Demos showcase (all 5 demos) in the browser"
    dependsOn("jsBrowserDevelopmentRun")
}

tasks.register<JavaExec>("runJvm") {
    group = "run"
    description = "Run headless JVM optical simulation summary for all 5 Materia demos"

    val jvmMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
    dependsOn(jvmMain.compileKotlinTaskName)

    mainClass.set("io.materia.examples.optics.MainKt")
    classpath = files(
        jvmMain.output.allOutputs,
        configurations.named("jvmRuntimeClasspath")
    )
}

tasks.register("run") {
    group = "run"
    description = "Alias for runJs"
    dependsOn("runJs")
}
