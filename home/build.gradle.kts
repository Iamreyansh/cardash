import java.util.Properties

plugins { id("com.android.application") version "8.13.0" }

// The release key stays outside the project. Without it, builds are signed with the test key.
val signing = File(System.getProperty("user.home"), ".cardash/signing.properties")

// No libraries on purpose: that is what keeps the app small and quick on displays with 1 GB of memory.
android {
    namespace = "app.cardash.home"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.cardash.home"
        minSdk = 21
        targetSdk = 36
        versionCode = 1
        versionName = providers.gradleProperty("cardash.version").getOrElse("0.1.0")
        buildConfigField("String", "RELEASES", "\"${providers.gradleProperty("cardash.releases").getOrElse("")}\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    dependenciesInfo { includeInApk = false }
    signingConfigs {
        if (signing.exists()) create("release") {
            val p = Properties().apply { signing.inputStream().use { load(it) } }
            storeFile = File(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            vcsInfo.include = false
            signingConfig = signingConfigs.getByName(if (signing.exists()) "release" else "debug")
        }
    }
    lint { abortOnError = true; checkReleaseBuilds = true; error += "NewApi"; disable += setOf("OldTargetApi", "GradleDependency", "AndroidGradlePluginVersion") }
}

dependencies { testImplementation("junit:junit:4.13.2") }
