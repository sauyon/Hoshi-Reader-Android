plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "moe.antimony.hoshi.webviewupgrade"
    buildToolsVersion = "37.0.0"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Vendored com.norman.webviewup reflectively hooks hidden AOSP binders by design.
        disable += setOf(
            "PrivateApi",
            "DiscouragedPrivateApi",
            "SoonBlockedPrivateApi",
            "BlockedPrivateApi",
            "ObsoleteSdkInt",
            "UnusedResources",
            "AndroidGradlePluginVersion",
            "GradleDependency",
            "NewerVersionAvailable",
            "OldTargetApi",
        )
    }
}

dependencies {
    implementation(libs.androidx.startup.runtime)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
