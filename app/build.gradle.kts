plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "com.glassagent.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.glassagent.android"
        minSdk = 26
        targetSdk = 35
        // CI đặt số bản = số lần chạy GitHub Actions để Android cho phép cài đè bản mới (tab Cập nhật).
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "").toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.0.$run"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_SHA", "\"${System.getenv("GITHUB_SHA") ?: ""}\"")
        buildConfigField("int", "BUILD_RUN", run.toString())
    }

    // Ký mọi bản CI bằng 1 khóa cố định (secret ANDROID_KEYSTORE_B64) để bản mới cài đè được bản cũ.
    // Không có khóa (build tại máy) thì dùng khóa debug mặc định như trước.
    val ksFile = System.getenv("GLASS_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ksFile != null) {
            create("glass") {
                storeFile = ksFile
                storePassword = System.getenv("GLASS_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("GLASS_KEY_ALIAS") ?: "glassagent"
                keyPassword = System.getenv("GLASS_KEY_PASSWORD") ?: System.getenv("GLASS_KEYSTORE_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            if (ksFile != null) signingConfig = signingConfigs.getByName("glass")
        }
        release {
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
        buildConfig = true
    }
    // Âm thanh, lời thoại của Lumi và luật lệnh tại máy, dùng chung với app iPhone.
    sourceSets["main"].assets.srcDirs("../sounds", "../lumi", "../local-actions")
    androidResources { ignoreAssetsPatterns += "!*.md" }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric cần tài nguyên Android để chụp ảnh màn hình xem trước (ScreenshotTest).
        unitTests.isIncludeAndroidResources = true
        // Maven Central hay chặn máy CI (HTTP 429), nên tải Android giả lập từ bản sao chính thức của Google.
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.id", "maven-central-google")
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    // Xem trước giao diện (@Preview) trong Android Studio.
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // Cắt, nén và đổi video bằng bộ mã hóa có sẵn của máy.
    implementation("androidx.media3:media3-transformer:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")

    // Gộp, tách và xoay PDF mà vẫn giữ nguyên chữ trong tệp.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Quét giấy tờ bằng máy quét có sẵn của Google; máy không có Dịch vụ Google Play thì dùng máy ảnh.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // Đọc chữ trong ảnh ngay trên máy, bộ đọc do Dịch vụ Google Play tải về.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")

    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")

    // Kiểm trên Android thật (RealPhoneTest), chạy bằng máy ảo ở CI: gradle connectedDebugAndroidTest
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    // Ảnh chụp màn hình xem trước chạy trên JVM (không cần điện thoại): gradle recordRoborazziDebug
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
}

// Ảnh chụp xem trước chạy riêng (gradle recordRoborazziDebug -PwithScreenshots) để không làm chậm/chặn unit test thường.
tasks.withType<Test>().configureEach {
    if (!project.hasProperty("withScreenshots")) {
        exclude("**/preview/ScreenshotTest*")
    }
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
