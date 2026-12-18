plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.ekincare"
    compileSdk = 35
    ndkVersion = "28.2.13676358"
    val versionMajor = 26
    val versionMinor = 11
    val versionPatch = 1
    val versionCodeNumber = 556

    defaultConfig {
        applicationId = "com.ekincare"
        minSdk = 30
        targetSdk = 35
        versionCode = versionCodeNumber
        versionName = "${versionMajor}.${versionMinor}.${versionPatch}"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // VAPT test builds only. Default (no flags) = production: everything ON.
        //   ./gradlew assembleRelease -PsslOff            -> ssl_off_with_root_check
        //   ./gradlew assembleRelease -ProotOff           -> ssl_on_without_root_check
        //   ./gradlew assembleRelease -PsslOff -ProotOff  -> ssl_off_without_root_check
        // NEVER upload a build made with these flags to the Play Store.
        val sslOff = project.hasProperty("sslOff")
        val rootOff = project.hasProperty("rootOff")
        buildConfigField("boolean", "SSL_PINNING", (!sslOff).toString())
        buildConfigField("boolean", "ROOT_CHECK", (!rootOff).toString())
        manifestPlaceholders["networkSecurityConfig"] =
            if (sslOff) "@xml/network_security_config_vapt" else "@xml/network_security_config"
    }
    buildFeatures {
        dataBinding = true
        viewBinding = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.play.services.location)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    implementation(libs.checkout)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.webkit)
    implementation(libs.picasso2.okhttp3.downloader)
    implementation (libs.intuit.sdp)
    implementation (libs.intuit.ssp)
    implementation (libs.rootbeer.lib)

}