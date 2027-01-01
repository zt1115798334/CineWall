import java.util.Properties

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
        versionCode = 105
        versionName = "0.37.5"
    }

    buildFeatures {
        compose = true
        // 崩溃页/备份要报版本号，AGP 8 默认不生成 BuildConfig
        buildConfig = true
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

    // 发布签名：路径/口令只从 local.properties 读，绝不进仓库。
    // 没配 RELEASE_STORE_FILE 时自动退回 debug 签名，保证 assembleRelease 随时能出可安装的包。
    val keystoreProps = Properties().apply {
        val local = rootProject.file("local.properties")
        if (local.exists()) local.inputStream().use { load(it) }
    }
    signingConfigs {
        create("release") {
            val storePath = keystoreProps.getProperty("RELEASE_STORE_FILE").orEmpty()
            if (storePath.isNotBlank()) {
                storeFile = rootProject.file(storePath)
                storePassword = keystoreProps.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = keystoreProps.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = keystoreProps.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    // targetSdk 锁在 28：饭太硬的加固 spider 包要 dlopen 缓存目录里的 .so，
    // target>=29 的 linker namespace 会直接拒掉。Play 上架的 targetSdk 检查对这份包无意义，关掉。
    lint {
        abortOnError = false
        checkReleaseBuilds = false
        disable += "ExpiredTargetSdkVersion"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            // 混淆先不开：99 个加固 spider 包靠反射 + dex 动态加载，R8 需要逐个补 keep 规则，
            // 上架前再做（docs/parity-tvbox.md 第六节排了这条）。
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystoreProps.getProperty("RELEASE_STORE_FILE").orEmpty().isNotBlank()) {
                signingConfigs.getByName("release")
            } else {
                // 没配密钥就直接复用 debug 签名：产物能装能测，包名仍是 com.cinewall.tv
                signingConfigs.getByName("debug")
            }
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
    // 网盘/AList 的直链走 OkHttp 取流：DefaultHttpDataSource 走 HttpURLConnection，遇到
    // AList 这种带 sign 的长 URL 会 BAD_HTTP_STATUS（同一个 URL 用 OkHttp 直接 200）。
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")
}
