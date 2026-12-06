import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Release signing is opt-in and lives entirely outside the repository.
 *
 * The properties file (key path, alias, optional passwords) is looked up from
 * `OSG_SIGNING_PROPERTIES` or the parent directory of the checkout. Passwords
 * may also come from `OSG_STORE_PASSWORD` / `OSG_KEY_PASSWORD`, which is how CI
 * injects repository secrets. Without that file the release variant is built
 * unsigned — it is then not installable and must not be published as an APK.
 */
val signingPropertiesFile: File? = listOfNotNull(
    System.getenv("OSG_SIGNING_PROPERTIES")?.takeIf { it.isNotBlank() }?.let { File(it) },
    File(rootDir.parentFile, "osg-signing.properties"),
).firstOrNull { it.isFile }

val signingProperties = Properties().apply {
    signingPropertiesFile?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.opensim.gateway.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.opensim.gateway"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (signingPropertiesFile != null) {
            create("release") {
                storeFile = File(signingProperties.getProperty("storeFile"))
                storePassword = System.getenv("OSG_STORE_PASSWORD")
                    ?: signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = System.getenv("OSG_KEY_PASSWORD")
                    ?: signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Null when no signing configuration is present: the build still
            // runs, but the APK is unsigned and therefore not installable.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // Room's exported schemas are assets for MigrationTestHelper.
    sourceSets["androidTest"].assets.srcDir("$rootDir/core/database/schemas")
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:models"))
    implementation(project(":core:database"))
    implementation(project(":core:security"))
    implementation(project(":telephony"))
    implementation(project(":gateway"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
