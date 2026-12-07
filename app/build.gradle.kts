plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.periodwidget"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.periodwidget"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            // R8 strips the unused Compose/Lifecycle code and shrinkResources drops
            // the drawables and strings nothing references. Signed with the debug
            // key so the smaller artifact is still installable for inspection.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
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
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// No annotation processor and no Room: the schema is one table, so plain
// SQLiteOpenHelper (see PeriodStore.kt) removes the kapt dependency entirely.
dependencies {
    val lifecycleVersion = "2.7.0"
    val activityVersion = "1.8.2"

    implementation("androidx.core:core-ktx:1.12.0")
    // No appcompat: the activity is pure Compose and the theme comes from the
    // platform, so the whole support-activity/vectordrawable/appcompat-resources
    // chain is dead weight here.
    implementation("androidx.activity:activity-compose:$activityVersion")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:$lifecycleVersion")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    // Icons come from material-icons-core only (it ships with material3). The
    // "extended" set is several thousand vectors; pulling it in for four glyphs
    // is the single biggest contributor to APK size in this project.
    implementation("androidx.compose.runtime:runtime-livedata")

    // CycleCalculator is a pure function over plain data, so the prediction
    // arithmetic is testable on the JVM without an emulator.
    testImplementation("junit:junit:4.13.2")
}
