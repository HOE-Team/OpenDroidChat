import java.util.Properties
import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.hoeteam.opendroidchat"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hoeteam.opendroidchat"
        minSdk = 23
        targetSdk = 36
        versionCode = 30
        versionName = "Stable-1.17-WeNeedSomePrivacy"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 签名配置：只有真正存在 keystore.properties 时才创建 release 签名。
    // 没有这个文件（F-Droid 的干净构建环境、CI 源码构建）时，release 退回 debug 签名，
    // 保证项目能直接从源码产出 APK——F-Droid 会用他们自己的密钥重新签名。
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    val hasReleaseKeystore = keystorePropertiesFile.exists()

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                println("[INFO] Found keystore.properties, using it for release signing")
                val keystoreProperties = Properties()
                keystoreProperties.load(keystorePropertiesFile.inputStream())

                val storeFileProp = keystoreProperties.getProperty("storeFile")
                val storePasswordProp = keystoreProperties.getProperty("storePassword")
                val keyAliasProp = keystoreProperties.getProperty("keyAlias")
                val keyPasswordProp = keystoreProperties.getProperty("keyPassword")

                storeFile = file(storeFileProp ?: error("Keystore file path not found in keystore.properties"))
                storePassword = storePasswordProp ?: error("Store password not found in keystore.properties")
                keyAlias = keyAliasProp ?: error("Key alias not found in keystore.properties")
                keyPassword = keyPasswordProp ?: error("Key password not found in keystore.properties")
            }
        } else {
            println(
                """
                |
                |[INFO] keystore.properties not found — release build falls back to the debug signing key.
                |       This is expected for F-Droid / CI source builds; F-Droid re-signs with its own key.
                |
                """.trimIndent()
            )
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }

        debug {
            isDebuggable = true
        }
    }


    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }
}

// markdown-renderer 0.46.0 依赖 kotlin-stdlib 2.4.21，会把整个 classpath 抬高，
// 而我们用的 Kotlin 编译器是 2.2.x，读不了 2.4 的元数据（KotlinMetadataMismatch）。
// 这里把 kotlin-stdlib 锁回编译器版本，运行时 API 完全兼容。
configurations.configureEach {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:2.2.10")
        // debug 与 release 解析出的 material3 版本不一致（1.3.1 vs 1.2.1），
        // 会导致同一份代码在两个变体里编译结果不同；这里统一到 release 使用的版本。
        force("androidx.compose.material3:material3:1.2.1")
        force("androidx.compose.material3:material3-android:1.2.1")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.2.10")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.2.10")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        // StrongSkipping 在当前 Compose 编译器里已是默认行为，无需显式传 featureFlag
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    // androidTest 不会继承 implementation 的 BOM 约束，因此这里必须再声明一次
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    implementation(libs.androidx.navigation.compose)

    // ViewModel Compose 扩展
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // DataStore (配置存储)
    implementation(libs.androidx.datastore.datastore.preferences6)

    // JSON 序列化/反序列化 (用于 DataStore 存储复杂对象)
    implementation(libs.com.google.code.gson.gson6)

    // LLM API 网络请求 (Ktor 客户端)
    implementation(libs.io.ktor.ktor.client.core6)
    implementation(libs.io.ktor.ktor.client.android6)
    implementation(libs.io.ktor.ktor.client.content.negotiation6)
    implementation(libs.io.ktor.ktor.serialization.kotlinx.json6)

    // Markdown 渲染：改用 Compose 原生的 multiplatform-markdown-renderer
    // - -m3：Material 3 主题
    // - -code：代码块语法高亮（Highlights）
    // - -coil3：Markdown 内图片加载
    implementation(libs.multiplatform.markdown.renderer)
    implementation(libs.multiplatform.markdown.renderer.m3)
    implementation(libs.multiplatform.markdown.renderer.code)
    implementation(libs.multiplatform.markdown.renderer.coil3)

    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.material.icons.extended)

    // AppCompat (用于 AppCompatDelegate.setApplicationLocales 多语言支持)
    implementation(libs.androidx.appcompat)
}
