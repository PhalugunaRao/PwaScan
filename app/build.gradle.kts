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

        buildConfigField("boolean", "SSL_PINNING", "true")
        buildConfigField("boolean", "ROOT_CHECK", "true")
        manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config"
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
            // libkc.so starts its Frida/root watchdog itself at load (release only; debug keeps debuggers working).
            externalNativeBuild { cmake { cppFlags += "-DKC_ENFORCE=1" } }
        }
        // Only explicit VAPT builds may disable controls. Release ignores both properties.
        // ./gradlew assembleVapt -PsslOff and/or -ProotOff
        if (project.hasProperty("sslOff") || project.hasProperty("rootOff")) {
            val releaseConfig = getByName("release")
            create("vapt") {
                initWith(releaseConfig)
                matchingFallbacks += "release"
                versionNameSuffix = "-vapt"
                if (project.hasProperty("sslOff")) {
                    buildConfigField("boolean", "SSL_PINNING", "false")
                    manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config_vapt"
                }
                externalNativeBuild { cmake { cppFlags += "-DKC_ENFORCE=1" } }
                if (project.hasProperty("rootOff")) {
                    buildConfigField("boolean", "ROOT_CHECK", "false")
                    externalNativeBuild { cmake { cppFlags += "-DKC_ROOT=0" } } // keep in step with ROOT_CHECK
                }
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
    implementation(libs.okhttp)
    implementation(libs.picasso2.okhttp3.downloader)
    implementation (libs.intuit.sdp)
    implementation (libs.intuit.ssp)
    implementation (libs.rootbeer.lib)

}