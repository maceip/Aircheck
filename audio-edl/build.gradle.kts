import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

abstract class ExtractOboePrefabTask : DefaultTask() {
    @get:InputFiles
    abstract val aarFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun extract() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val aar = aarFiles.singleFile
        ZipFile(aar).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("prefab/modules/oboe/") }
                .forEach { entry ->
                    val dest = out.resolve(entry.name.removePrefix("prefab/modules/oboe/"))
                    dest.parentFile.mkdirs()
                    zip.getInputStream(entry).use { input -> dest.outputStream().use { input.copyTo(it) } }
                }
        }
    }
}

val oboeAar: Configuration by configurations.creating
val oboePrefabOutDir = layout.buildDirectory.dir("generated/oboe-prefab")

val extractOboePrefab by tasks.registering(ExtractOboePrefabTask::class) {
    aarFiles.from(oboeAar)
    outputDir.set(oboePrefabOutDir)
}

android {
    namespace = "com.voicestudio.edl"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = providers.gradleProperty("minSdkOverride").orNull?.toIntOrNull() ?: 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-O3")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DOBOE_PREFAB_DIR=${oboePrefabOutDir.get().asFile.absolutePath}"
                )
            }
        }
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        prefab = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.google.oboe)
    oboeAar(libs.google.oboe)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.matching { it.name.startsWith("configureCMake") }.configureEach {
    dependsOn(extractOboePrefab)
}
