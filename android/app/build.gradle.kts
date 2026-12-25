import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** The NDK both AGP and cargo-ndk build with: AGP 9.5's default (r28c). */
val ndkVersionUsed = "28.2.13676358"

/** ABIs to package: `-Panima.abis=x86_64` builds only the emulator's. */
val packagedAbis: List<String> =
    (findProperty("anima.abis") as String? ?: "arm64-v8a,x86_64")
        .split(',').map { it.trim() }.filter { it.isNotEmpty() }

android {
    namespace = "eu.animaengine.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = ndkVersionUsed

    defaultConfig {
        applicationId = "eu.animaengine.android"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "0.1.0-alpha.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += packagedAbis
        }
    }

    lint {
        // The ABIs come from a property lint cannot read; x86_64 is built
        // unless a build asks for fewer.
        disable += "ChromeOsAbiSupport"
        // Whether a newer library exists is a question for an update, not
        // for every build: a release elsewhere must not fail this one.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        warningsAsErrors = true
        abortOnError = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // Uncompressed and page-aligned in the APK, so they are mapped
            // straight from it (16 KB page sizes included).
            useLegacyPackaging = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

/**
 * Builds the engine's native library (crates/anima-android) for the
 * packaged ABIs with cargo-ndk, into a generated jniLibs directory.
 *
 * It always runs: cargo decides what is out of date, across the whole
 * Rust workspace, far better than a list of inputs here would — and a run
 * with nothing to do takes a second. The output directory is emptied
 * first, so a library for an ABI no longer packaged cannot linger.
 */
abstract class CargoNdk : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @get:Internal abstract val workspace: DirectoryProperty
    @get:Internal abstract val ndkDirectory: DirectoryProperty
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val platform: Property<Int>
    @get:Input abstract val cargo: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun build() {
        files.delete { delete(outputDir) }
        val args = mutableListOf("ndk", "--platform", platform.get().toString())
        abis.get().forEach { args += listOf("-t", it) }
        args += listOf(
            "-o", outputDir.get().asFile.absolutePath,
            "build", "--locked", "--release", "-p", "anima-android",
        )
        exec.exec {
            workingDir = workspace.get().asFile
            executable = cargo.get()
            args(args)
            environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.absolutePath)
        }
    }
}

/** cargo from $CARGO, else rustup's default place, else the PATH. */
val cargoExecutable: String =
    System.getenv("CARGO")
        ?: File(System.getProperty("user.home"), ".cargo/bin/cargo").takeIf { it.canExecute() }?.path
        ?: "cargo"

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val cargoTask = tasks.register<CargoNdk>("cargoNdk$name") {
            workspace.set(rootProject.layout.projectDirectory.dir(".."))
            ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
            abis.set(packagedAbis)
            platform.set(26)
            cargo.set(cargoExecutable)
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoTask, CargoNdk::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
