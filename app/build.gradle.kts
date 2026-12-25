import java.util.Properties

plugins { id("com.android.application") }

val signingProperties = Properties()
val signingFile = rootProject.file("keystore.properties")
if (signingFile.isFile) signingFile.inputStream().use { signingProperties.load(it) }
val signingKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val releaseSigningReady = signingKeys.all { !signingProperties.getProperty(it).isNullOrBlank() } &&
    rootProject.file(signingProperties.getProperty("storeFile", "missing")).isFile
if (gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) } && !releaseSigningReady) {
    throw GradleException("Release signing is not configured. Run scripts/setup-keys.sh (Linux) or scripts\\setup-keys.ps1 (Windows) first.")
}

val appVersionName = providers.gradleProperty("ncell.version").get().trim()
val versionParts = appVersionName.split('.').mapNotNull { it.toIntOrNull() }
require(versionParts.size == 3 && versionParts.all { it >= 0 } && versionParts[1] < 100 && versionParts[2] < 100) {
    "ncell.version in gradle.properties must be X.Y.Z with Y,Z < 100 (got '$appVersionName')"
}
val appVersionCode = versionParts[0] * 10000 + versionParts[1] * 100 + versionParts[2]

android {
    namespace = "com.ncell.mod"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ncell.mod"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }
    signingConfigs {
        if (releaseSigningReady) create("release") {
            storeFile = rootProject.file(signingProperties.getProperty("storeFile"))
            storePassword = signingProperties.getProperty("storePassword")
            keyAlias = signingProperties.getProperty("keyAlias")
            keyPassword = signingProperties.getProperty("keyPassword")
            enableV1Signing = false
            enableV2Signing = true
            enableV3Signing = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    packaging {
        resources {
            // Remove this Kotlin metadata exclusion if the app later needs Kotlin reflection.
            excludes += setOf(
                "kotlin/**",
                "META-INF/com/android/build/gradle/app-metadata.properties",
                "META-INF/version-control-info.textproto"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
