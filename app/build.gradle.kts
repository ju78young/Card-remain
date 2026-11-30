plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nurungji.corpcard"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.nurungji.corpcard"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    signingConfigs {
        // 기존 설치본을 덮어쓰려면 서명 키가 같아야 하므로 디버그 키스토어를 찾아 지정한다.
        getByName("debug") {
            val candidates = listOfNotNull(
                System.getenv("NURUNGJI_KEYSTORE"),
                System.getenv("HOME")?.let { "$it/.android/debug.keystore" },
                "/workspace/.android/debug.keystore"
            )
            val store = candidates.map { File(it) }.firstOrNull { it.exists() }
            if (store != null) {
                storeFile = store
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                logger.lifecycle("디버그 서명 키: ${store.absolutePath}")
            } else {
                logger.warn("디버그 키스토어를 찾지 못했습니다 — 기본 서명을 사용합니다")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

tasks.withType<Test>().configureEach {
    // 미리보기용 상태 JSON 을 프로젝트 폴더에 떨어뜨릴 수 있게 경로를 넘긴다
    systemProperty("corpcard.projectDir", rootProject.projectDir.absolutePath)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
