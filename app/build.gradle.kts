import java.util.Properties
import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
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
        versionCode = 28
        versionName = "Stable-1.15Fix-RefactorNRefactorV2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val isReleaseBuild = gradle.startParameter.taskNames.any {
                it.contains("release", ignoreCase = true)
            }

            // 如果是 debug 构建，直接跳过 release 签名配置
            if (!isReleaseBuild) {
                println("[INFO] Debug build detected, skipping release signing configuration")
                return@create
            }

            // 只有 release 构建才需要配置签名
            val keystorePropertiesFile = rootProject.file("keystore.properties")

            if (keystorePropertiesFile.exists()) {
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
            } else {
                println("""
                    |
                    |⚠️  keystore.properties not found for release build
                    |🔧 Using debug signing key for release (not recommended for production)
                    |📖 To configure release signing, see CONTRIBUTING.md
                    |
                """.trimIndent())
                // 不配置 signingConfig，让 release 构建使用 debug 签名
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 如果 release signing 有配置就用，没有就用 debug 签名
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.2.10")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.2.10")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        // Compose 稳定性配置：列表项里的 Message/Color/Modifier 等无法被自动推断为稳定，
        // 开启强跳过后，未变化的消息气泡会真正跳过重组（对长对话滚动与流式输出很关键）
        freeCompilerArgs.addAll(
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:strongSkipping=true"
        )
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
