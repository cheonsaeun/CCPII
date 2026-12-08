import java.net.URI

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// HTTPS 서버를 쓰려면 -Psilverpass.syncUrl=<주소>를 지정한다.
val syncUrl = providers.gradleProperty("silverpass.syncUrl").orNull?.trim()?.trimEnd('/').orEmpty()
if (syncUrl.isNotEmpty()) {
    val url = URI(syncUrl)
    require(url.scheme == "https" && url.host != null && url.userInfo == null &&
        url.rawQuery == null && url.rawFragment == null && '\"' !in syncUrl && '\\' !in syncUrl) {
        "silverpass.syncUrl에는 사용자 정보, 쿼리, 프래그먼트가 없는 HTTPS 주소를 지정하세요."
    }
}

// 차량 앱과 모바일 앱이 함께 쓰는 조건 판정·모의 할인권·로컬 저장·공통 UI
android {
    namespace = "com.silverpass.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 28
        buildConfigField("String", "SYNC_BASE_URL", "\"$syncUrl\"")
    }
    buildTypes {
        debug {
            val debugUrl = syncUrl.ifEmpty { "http://127.0.0.1:8080" }
            buildConfigField("String", "SYNC_BASE_URL", "\"$debugUrl\"")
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
    api(libs.androidx.core.ktx)
    api(libs.androidx.lifecycle.runtime.ktx)
    api(libs.androidx.lifecycle.runtime.compose)
    api(libs.androidx.lifecycle.viewmodel.compose)
    api(libs.androidx.activity.compose)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.ui)
    api(libs.androidx.ui.graphics)
    api(libs.androidx.material3)
    debugApi(libs.androidx.ui.tooling)
    testImplementation(libs.junit)
}
