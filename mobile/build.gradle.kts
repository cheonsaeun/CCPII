import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// 실버패스 모바일 앱. 일반 Android 휴대전화용.
android {
    namespace = "com.silverpass.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.silverpass.mobile"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.2.0"
        // 네이버 지도 Client ID는 Git에서 제외한 secrets/naver-map.properties에서 읽는다. 없으면 지도 대신 경로 그림만 보인다.
        val mapProps = Properties().apply {
            rootProject.file("secrets/naver-map.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val mapId = mapProps.getProperty("MAP_CLIENT_ID", "")
        manifestPlaceholders["naverMapClientId"] = mapId
        buildConfigField("boolean", "HAS_NAVER_MAP", mapId.isNotBlank().toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
}

dependencies {
    implementation(project(":core"))
    implementation(libs.naver.map)
}
