import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// 푸시 알림(FCM): app/google-services.json 이 있을 때만 켠다. 없으면 푸시 없이(15분마다 확인) 동작한다.
//   Firebase 콘솔에서 안드로이드 앱(com.example.android_project)을 등록하고 받은 파일을 app/ 폴더에 넣는다.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// 서버 주소는 android-app/local.properties 의 roomade.baseUrl 로 바꾼다.
// 없으면 에뮬레이터용 기본값(10.0.2.2)을 쓴다. 실제 폰에서는 PC의 내부 IP로 바꾼다.
//   예) 시연(PC 서버):  roomade.baseUrl=http://192.168.0.10:3000/
//       배포(HTTPS):   roomade.baseUrl=https://이름.duckdns.org/
// 주소가 https:// 이면 암호화되지 않은 HTTP 통신을 앱에서 아예 막는다.
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
// 빌드할 때 -Proomade.baseUrl=... 로 주면 local.properties 보다 먼저 쓴다. (배포 서버용 APK를 따로 만들 때)
//   예) gradlew :app:assembleDebug -Proomade.baseUrl=https://roommade.duckdns.org/
val serverBaseUrl: String = (providers.gradleProperty("roomade.baseUrl").orNull
    ?: localProps.getProperty("roomade.baseUrl") ?: "http://10.0.2.2:3000/")
    .trim()
    .let { if (it.endsWith("/")) it else "$it/" }

// 정식(배포용) 서명: 키 정보 파일 경로를 local.properties 의 roomade.signingFile 로 준다. (Git에 올리지 않는 파일)
//   파일 내용: storeFile=..., storePassword=..., keyAlias=..., keyPassword=...
//   없으면 release 빌드는 서명 없이 만들어진다(설치 불가). 서명 키를 잃어버리면 앱을 업데이트할 수 없으니 따로 보관한다.
val signingProps = Properties().apply {
    val path = providers.gradleProperty("roomade.signingFile").orNull ?: localProps.getProperty("roomade.signingFile")
    if (path != null && file(path).exists()) file(path).inputStream().use { load(it) }
}

android {
    namespace = "com.example.android_project"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // 앱 고유 이름. 1.4.0 에서 com.example.android_project 에서 바꿨다. (Firebase에도 이 이름으로 등록돼 있어야 한다)
        applicationId = "com.halfway.roommade"
        minSdk = 35
        targetSdk = 37
        versionCode = 6
        versionName = "1.4.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "BASE_URL", "\"$serverBaseUrl\"")
        // HTTP 서버(시연용 PC)일 때만 평문 통신을 허용한다. (AndroidManifest 의 usesCleartextTraffic)
        manifestPlaceholders["usesCleartext"] = serverBaseUrl.startsWith("http://").toString()
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // 배포용: gradlew :app:assembleRelease -Proomade.baseUrl=https://roommade.duckdns.org/
        release {
            optimization {
                enable = false
            }
            signingConfig = signingConfigs.findByName("release")
            // 지원 기기(Android 15 이상)는 모두 64비트 ARM 이라 그 부품만 넣어 용량을 줄인다.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    // AuthInterceptor에서 OkHttp 4의 Kotlin 문법(response.code)을 쓰므로 버전을 명시한다.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // 폰 알림창 알림: 앱이 꺼져 있어도 주기적으로 서버의 새 알림을 확인한다.
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")

    // QR 스캔 (Roomade-main에서 가져옴): 카메라 + ML Kit 바코드
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // 포장지 글자 읽기(유통기한·상품명). 한글 모델은 폰의 Google Play 서비스가 받아 두고(앱 크기 절약),
    // 인식은 폰 안에서만 한다. (AndroidManifest 의 com.google.mlkit.vision.DEPENDENCIES)
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.1")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
}