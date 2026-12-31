plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cinewall.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.cinewall.tv"
        minSdk = 26
        // 必须是 28，不要改成 34：饭太硬这类接口的 99 个站点全在「加固包」里，
        // 它们在运行时把 assets 内的 .so 落到 cache 目录再 System.load（如 cache/.wexlib*）。
        // Android 10 起对 targetSdk>=29 的应用收紧 linker namespace，`dlopen` 只能加载
        // /data/app 下的库，于是加固包必然抛
        // `UnsatisfiedLinkError: dlopen failed: library ".../cache/.wexlibxxx" not found`
        // （文件其实就在那儿，报 not found 是 linker 拒绝的说法）。降到 28 才允许从 data 目录加载。
        targetSdk = 28
        versionCode = 24
        versionName = "0.11.0"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // media3 的 PlayerView / ExoPlayer 部分 API 标记为 UnstableApi
        freeCompilerArgs += "-opt-in=androidx.media3.common.util.UnstableApi"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    // CatVod 宿主 API（FongMi/CatVodSpider 的 catvod-api.jar，GPL-3.0 系谱）：
    // type 3 的 spider 包按这套签名编译，宿主必须提供同名同签名的类，否则 DexClassLoader 里必然 NoClassDefFoundError。
    implementation(files("libs/catvod-api.jar"))
    implementation("com.orhanobut:logger:2.2.0")
    implementation("androidx.preference:preference:1.2.1")
    implementation("com.google.guava:guava:33.2.1-android")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
}
