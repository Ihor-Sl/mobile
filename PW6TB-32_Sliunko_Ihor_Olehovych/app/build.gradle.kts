import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // ПЗ 22, 23: серіалізація журналу та індексу вкладень у JSON
    alias(libs.plugins.kotlin.serialization)
}

// ПЗ 27: паролі та шлях до keystore зберігаються поза системою контролю версій (keystore.properties у .gitignore)
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasReleaseKey = keystoreProps.getProperty("storeFile") != null

android {
    namespace = "com.example.myapplication"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Ідентифікатор у Google Play: домен com.example заборонений для публікації
        applicationId = "ua.kpi.tv32.emergencypower"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "6.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // ПЗ 27: підпис release-збірки ключем розробника
    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    // ПЗ 27: два варіанти застосунку — демонстраційний і повний
    flavorDimensions += "edition"
    productFlavors {
        create("demo") {
            dimension = "edition"
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo"
            resValue("string", "app_name", "Аварійне живлення (демо)")
            buildConfigField("boolean", "DEMO", "true")
        }
        create("full") {
            dimension = "edition"
            isDefault = true
            resValue("string", "app_name", "Аварійне живлення")
            buildConfigField("boolean", "DEMO", "false")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // ПЗ 25: звіти покриття коду (JaCoCo) для модульних і UI-тестів
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
        }
        release {
            // ПЗ 27: R8 — скорочення та обфускація коду, видалення невикористаних ресурсів
            optimization {
                enable = true
            }
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else null
        }
    }
    testCoverage {
        jacocoVersion = "0.8.14"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    testOptions {
        // ПЗ 25: android.util.Log та інші заглушки android.jar повертають значення за замовчуванням
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    // ViewModel для Compose та збір StateFlow з урахуванням життєвого циклу
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    // ПЗ 22, 23: JSON без рефлексії (стійкий до обфускації R8)
    implementation(libs.kotlinx.serialization.json)
    // ПЗ 22: графіки аналітики журналу відключень
    implementation(libs.mpandroidchart)
    // ПЗ 23: орієнтація фото з камери (EXIF)
    implementation(libs.androidx.exifinterface)
    // ПЗ 26: збереження вибраної теми та налаштувань моніторингу
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// ПЗ 25: один запуск усіх перевірок — модульні та інтеграційні тести, звіт покриття і UI-тести на пристрої
tasks.register("pw6AllTests") {
    group = "verification"
    description = "Модульні, інтеграційні та UI-тести з HTML-звітами й покриттям коду"
    dependsOn("testFullDebugUnitTest", "createFullDebugUnitTestCoverageReport", "connectedFullDebugAndroidTest")
}
