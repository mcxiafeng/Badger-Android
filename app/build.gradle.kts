import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    // AGP 9 起内置 Kotlin 编译，org.jetbrains.kotlin.android 插件不再应用（KGP 2.3.0 由根 buildscript classpath 声明）
    alias(libs.plugins.composeCompiler)
    // Miuix Nav 的 rememberNavBackStack 通过 kotlinx-serialization 持久化路由栈
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
}

// 版本号唯一来源是根目录 version.properties（规则见 docs/VERSIONING.md），此处不得硬编码
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val versionPropName = versionProps.getProperty("VERSION_NAME").trim()
val versionPropCode = versionProps.getProperty("VERSION_CODE").trim().toInt()
val alphaSeq = versionProps.getProperty("ALPHA_SEQUENCE").trim().toInt()
val betaSeq = versionProps.getProperty("BETA_SEQUENCE").trim().toInt()

// Debug 动态标识（规则见 docs/VERSIONING.md）：-dev.<构建时间>.<Git短SHA>[.dirty]，用于追溯 APK 来源，不进版本管理
fun runGit(vararg args: String): String? = try {
    val proc = ProcessBuilder("git", *args).start()
    val out = proc.inputStream.bufferedReader().readText().trim()
    proc.waitFor()
    if (proc.exitValue() == 0 && out.isNotEmpty()) out else null
} catch (e: Exception) {
    logger.warn("DebugBuildInfoTester: 读取 Git 信息失败，回退 nogit：${e.message}")
    null
}
val gitShortSha = runGit("rev-parse", "--short=7", "HEAD") ?: "nogit"
val gitDirty = runGit("status", "--porcelain")?.isNotBlank() ?: false
val buildStamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd.HHmmss"))
val debugVersionSuffix = "-dev.$buildStamp.$gitShortSha${if (gitDirty) ".dirty" else ""}"
// Debug 使用固定版本号，不消耗分发 VERSION_CODE；与既有 debug 安装持平，避免覆盖安装被判降级
val debugVersionCode = 3

android {
    namespace = "top.mcxiafeng.badger"
    compileSdk = 37

    val keystoreFile = System.getenv("KEYSTORE_FILE")
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val keyAlias = System.getenv("KEY_ALIAS")
    val keyPassword = System.getenv("KEY_PASSWORD")

    signingConfigs {
        create("release") {
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "top.mcxiafeng.badger"
        minSdk = 26
        targetSdk = 37
        versionCode = versionPropCode
        versionName = versionPropName

        buildConfigField("String", "BUILD_DATE", "\"${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))}\"")
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            isShrinkResources = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = debugVersionSuffix
        }
        create("beta") {
            isMinifyEnabled = true
            isShrinkResources = true
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta.$betaSeq"
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // RC 渠道已取消（精简为 Debug/Alpha/Beta/Release 四渠道，规则见 docs/VERSIONING.md）
        create("alpha") {
            initWith(getByName("beta"))
            applicationIdSuffix = ".alpha"
            versionNameSuffix = "-alpha.$alphaSeq"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // miuix 0.9.5-rc01 的 inline 函数为 JVM 21 字节码，项目 target 必须对齐（构建机 JDK 21）
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        baseline = file("lint-baseline.xml")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
    // miuix-nav 0.9.5-rc01 的 inline 函数为 JVM 21 字节码，项目 target 必须对齐（构建机 JDK 21）
    compileSdkMinor = 0
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// AGP 9.1.1 起可直接使用 compose 1.13 家族与 miuix 0.9.5-rc01 的原生依赖声明，不再需要版本固定策略。
androidComponents {
    onVariants { variant ->
        val appName = "Badger"
        variant.outputs.forEach { output ->
            // AGP 9 新 Variant API 移除了 APK 改名能力（issuetracker.google.com/issues/480062612），
            // 官方未补前暂用 impl 类；升级 AGP 时需回归此块。
            val impl = output as? com.android.build.api.variant.impl.VariantOutputImpl ?: return@forEach
            val abi = impl.filters.firstOrNull {
                it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI
            }?.identifier ?: "universal"
            // BuildType DSL 无 versionCode（仅 defaultConfig/productFlavors 有），Debug 固定版本号经 Variant API 覆盖
            if (variant.name == "debug") {
                impl.versionCode.set(debugVersionCode)
            }
            val version = "${impl.versionName.get()}-${impl.versionCode.get()}"
            // debug 动态版本名已内嵌构建时间与 SHA，文件名不再重复拼时间戳；alpha/beta/release 版本名无时间，需时间戳区分每轮构建
            val stamp = if (variant.name == "debug") "" else "-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}"
            // 命名规则见 docs/VERSIONING.md：Badger-<版本名>-<code>-<渠道>-<abi>[-<日期时间>].apk
            impl.outputFileName.set("${appName}-${version}-${variant.name}-${abi}${stamp}.apk")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

tasks.withType<Test>().configureEach {
    maxParallelForks = 1
    // [修复防御]: JDK 17+ 默认禁止 self-attach，但 mockk 通过 ByteBuddy 用 self-attach 安装 javaagent。
    // 没有这个 flag，所有用到 mockk 的单元测试在 setup() 阶段就抛 IllegalStateException 崩溃。
    systemProperty("jdk.attach.allowAttachSelf", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.androidx.lifecycle.viewmodelCompose)
    implementation(libs.androidx.lifecycle.runtimeCompose)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.nav)

    implementation(libs.zxing.core)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.room.paging)
    ksp(libs.room.compiler)

    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    implementation(libs.mlkit.chinese)

    implementation(libs.wechat.qrcode.opencv)
    implementation(libs.wechat.qrcode.opencv.armv64)
    implementation(libs.wechat.qrcode.opencv.armv7a)
    implementation(libs.wechat.qrcode.opencv.x64)
    implementation(libs.wechat.qrcode)

    implementation(libs.gson)
    implementation(libs.okhttp)
    implementation(libs.tink.android)
    implementation(libs.exifinterface)
    implementation(libs.palette)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.paging.runtime)
    implementation(libs.paging.compose)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    implementation(libs.hilt.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.mockk)
    testImplementation(libs.mockk.android)
    testImplementation(libs.truth)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.room.runtime)
    testImplementation(libs.room.ktx)
    testImplementation(libs.room.testing)
    testImplementation(libs.gson)
    testImplementation(libs.zxing.core)
    kspTest(libs.room.compiler)
}
