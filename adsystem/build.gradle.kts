plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "com.vishal.adsystem"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    api(libs.androidx.appcompat)
    api(libs.androidx.core.ktx)
    api(libs.androidx.constraintlayout)
    api(libs.androidx.browser)
    api(libs.shimmer)
    api("androidx.lifecycle:lifecycle-process:2.9.0")
    api("androidx.lifecycle:lifecycle-livedata-ktx:2.9.0")

    // Ads: AdMob + UMP + Mediation
    api("com.google.android.gms:play-services-ads:25.5.0")
    api("com.google.android.ump:user-messaging-platform:4.0.0")
    api("com.google.ads.mediation:facebook:6.21.0.3")
    api("com.google.ads.mediation:vungle:7.8.0.0")
    api("com.google.ads.mediation:unity:4.19.0.1")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.github.vishalPrajapati10"
            artifactId = "adsystem"
            version = "1.0.0"

            afterEvaluate {
                from(components["release"])
            }
        }
    }
}
