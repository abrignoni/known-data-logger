plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The commit the APK was built from, and whether the tree had changes not in that commit, so a
// session can record which build ran it. Null when git is not there (a source tarball). No build
// time is embedded, so a build from a clean tag stays reproducible.
fun git(vararg args: String): String? = try {
    val out = providers.exec { commandLine("git", *args); isIgnoreExitValue = true }
    if (out.result.get().exitValue == 0) out.standardOutput.asText.get().trim() else null
} catch (e: Exception) { null }
val gitCommit: String? = git("rev-parse", "HEAD")?.takeIf { Regex("[0-9a-f]{40}").matches(it) }
val gitDirty: Boolean? = if (gitCommit == null) null else git("status", "--porcelain")?.isNotEmpty()

android {
    namespace = "com.abrignoni.knowndatalogger"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.abrignoni.knowndatalogger"
        minSdk = 26
        targetSdk = 36
        versionCode = 9
        versionName = "0.6.0"
        buildConfigField("String", "GIT_COMMIT", gitCommit?.let { "\"$it\"" } ?: "null")
        buildConfigField("Boolean", "GIT_DIRTY", gitDirty?.toString() ?: "null")
    }

    // Release signing reads the keystore from the builder's own ~/.gradle/gradle.properties, never
    // from the repo. Without those four settings a release build comes out unsigned
    // (app-release-unsigned.apk), never signed with the debug key.
    val storeFile = providers.gradleProperty("KDL_RELEASE_STORE_FILE").orNull
    val storePassword = providers.gradleProperty("KDL_RELEASE_STORE_PASSWORD").orNull
    val keyAlias = providers.gradleProperty("KDL_RELEASE_KEY_ALIAS").orNull
    val keyPassword = providers.gradleProperty("KDL_RELEASE_KEY_PASSWORD").orNull
    val canSign = listOf(storeFile, storePassword, keyAlias, keyPassword).all { !it.isNullOrBlank() }
    signingConfigs {
        if (canSign) create("release") {
            this.storeFile = file(storeFile!!)
            this.storePassword = storePassword
            this.keyAlias = keyAlias
            this.keyPassword = keyPassword
            enableV1Signing = false
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (canSign) signingConfig = signingConfigs.getByName("release")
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}

// Replay recorded sessions in unit tests: KDL_REPLAY_DIR=<dir of replay folders> ./gradlew testDebugUnitTest
tasks.withType<Test>().configureEach {
    systemProperty("kdl.replay", System.getenv("KDL_REPLAY_DIR") ?: "")
    inputs.property("kdl.replay", System.getenv("KDL_REPLAY_DIR") ?: "")
}
