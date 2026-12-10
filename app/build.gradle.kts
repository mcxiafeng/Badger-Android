import com.android.build.api.variant.FilterConfiguration
import com.android.build.api.variant.impl.VariantOutputImpl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

plugins {
    alias(libs.plugins.androidApplication)
    // AGP 9 起内置 Kotlin 编译，org.jetbrains.kotlin.android 插件不再应用（KGP 2.3.0 由根 buildscript classpath 声明）
    alias(libs.plugins.composeCompiler)
    // Miuix Nav 的 rememberNavBackStack 通过 kotlinx-serialization 持久化路由栈
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
}

// 产品基础版本及历史下限来自根目录 version.properties，分发版本号按选期生成。
val minimumVersionCode = 3
val maxAndroidVersionCode = 2_100_000_000L
val versionEntries = rootProject.file("version.properties").readLines()
    .map(String::trim)
    .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
    .map { line ->
        val parts = line.split("=", limit = 2)
        require(parts.size == 2) { "VersionConfigTester: 版本字段必须使用 KEY=VALUE 格式" }
        parts[0].trim() to parts[1].trim()
    }
val versionProps = versionEntries.toMap()
require(versionEntries.size == versionProps.size) { "VersionConfigTester: 版本字段不得重复" }
require(versionProps.keys == setOf("VERSION_NAME", "VERSION_CODE_FLOOR")) {
    "VersionConfigTester: version.properties 必须且只能包含 VERSION_NAME 和 VERSION_CODE_FLOOR"
}
val versionPropName = versionProps.getValue("VERSION_NAME")
val versionCodeFloorText = versionProps.getValue("VERSION_CODE_FLOOR")
require(versionCodeFloorText.matches(Regex("[1-9][0-9]*"))) {
    "VersionConfigTester: VERSION_CODE_FLOOR 必须是无前导零的正整数"
}
val versionCodeFloor = versionCodeFloorText.toIntOrNull()
    ?: error("VersionConfigTester: VERSION_CODE_FLOOR 超出整数范围")
require(versionCodeFloor in minimumVersionCode..maxAndroidVersionCode.toInt()) {
    "VersionConfigTester: VERSION_CODE_FLOOR 超出允许范围"
}
require(versionPropName.matches(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"))) {
    "VersionConfigTester: VERSION_NAME 必须为 MAJOR.MINOR.PATCH"
}
val releaseZone = ZoneOffset.ofHours(8)
val releaseDate = System.getenv("BADGER_RELEASE_DATE")?.let(LocalDate::parse)
    ?: LocalDate.now(releaseZone)
val releaseStamp = releaseDate.format(DateTimeFormatter.BASIC_ISO_DATE)
val channelRanks = mapOf("foxfire" to 1, "trail" to 2, "hearth" to 3)
fun channelVersionCode(channel: String): Int {
    val code = releaseStamp.toLong() * 10 + channelRanks.getValue(channel)
    require(code > versionCodeFloor && code <= maxAndroidVersionCode) {
        "VersionConfigTester: 分发版本号超出范围或低于历史下限"
    }
    return code.toInt()
}

fun runGit(vararg args: String): String? = try {
    val proc = ProcessBuilder("git", *args).start()
    val out = proc.inputStream.bufferedReader().readText().trim()
    proc.waitFor()
    if (proc.exitValue() == 0 && out.isNotEmpty()) out else null
} catch (e: Exception) {
    logger.warn("DenBuildInfoTester: 读取 Git 信息失败，回退 nogit：${e.message}")
    null
}
val gitShortSha = runGit("rev-parse", "--short=7", "HEAD") ?: "nogit"
val gitDirty = runGit("status", "--porcelain")?.isNotBlank() ?: false
val buildStamp = LocalDateTime.now(releaseZone).format(DateTimeFormatter.ofPattern("yyyyMMdd.HHmmss"))
val denVersionSuffix = "-den.$buildStamp.$gitShortSha${if (gitDirty) ".dirty" else ""}"
// Den 不参与分发版本递增。
val denVersionCode = minimumVersionCode
logger.lifecycle("VersionConfigTester: base=$versionPropName, releaseDate=$releaseDate, source=$gitShortSha")

val denKeystoreFile = file("${System.getProperty("user.home")}/.android/badger-den.keystore")
val denKeyValidityDays = 10_000
val denKeySize = 2048
val generateDenKeystore = tasks.register<Exec>("generateDenKeystore") {
    description = "Creates the Den development signing key on first use."
    outputs.file(denKeystoreFile)
    onlyIf { !denKeystoreFile.isFile }
    val keytoolName = if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool"
    commandLine(
        "${System.getProperty("java.home")}/bin/$keytoolName",
        "-genkeypair", "-storetype", "PKCS12", "-keystore", denKeystoreFile.absolutePath,
        "-storepass", "android", "-keypass", "android", "-alias", "den",
        "-dname", "CN=Android Den,O=Android,C=US", "-keyalg", "RSA",
        "-keysize", denKeySize.toString(), "-validity", denKeyValidityDays.toString()
    )
    doFirst {
        check(denKeystoreFile.parentFile.isDirectory || denKeystoreFile.parentFile.mkdirs())
        logger.lifecycle("DenSigningTester: 创建 Den 开发签名密钥")
    }
}
tasks.matching { it.name == "validateSigningDen" }.configureEach {
    dependsOn(generateDenKeystore)
}

android {
    namespace = "top.mcxiafeng.badger"
    compileSdk = 37

    val keystoreFile = System.getenv("KEYSTORE_FILE")
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val keyAlias = System.getenv("KEY_ALIAS")
    val keyPassword = System.getenv("KEY_PASSWORD")

    signingConfigs {
        create("den") {
            storeFile = denKeystoreFile
            storePassword = "android"
            this.keyAlias = "den"
            this.keyPassword = "android"
        }
        create("hearth") {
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
        versionCode = versionCodeFloor
        versionName = versionPropName

        buildConfigField("String", "BUILD_DATE", "\"${buildStamp.substringBefore('.')}\"")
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
        create("den") {
            isDefault = true
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("den")
            applicationIdSuffix = ".den"
            versionNameSuffix = denVersionSuffix
            matchingFallbacks += "debug"
            buildConfigField("String", "CHANNEL", "\"den\"")
        }
        create("hearth") {
            isMinifyEnabled = true
            isShrinkResources = true
            matchingFallbacks += "release"
            buildConfigField("String", "CHANNEL", "\"hearth\"")
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("hearth")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        listOf("foxfire", "trail").forEach { channel ->
            create(channel) {
                initWith(getByName("hearth"))
                applicationIdSuffix = ".$channel"
                versionNameSuffix = "-$channel.$releaseStamp"
                buildConfigField("String", "CHANNEL", "\"$channel\"")
            }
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

    testBuildType = "den"
    sourceSets.getByName("test").resources.directories.add("schemas")
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
    // miuix-nav 0.9.5-rc01 的 inline 函数为 JVM 21 字节码，项目 target 必须对齐（构建机 JDK 21）
    compileSdkMinor = 0
}

tasks.withType<Test>().configureEach {
    inputs.property("publishedRoomVersions", providers.environmentVariable("BADGER_PUBLISHED_ROOM_VERSIONS").orElse(""))
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// AGP 9.1.1 起可直接使用 compose 1.13 家族与 miuix 0.9.5-rc01 的原生依赖声明，不再需要版本固定策略。
androidComponents {
    // AGP 自动声明 debug/release；禁用其变体，避免生成旧任务和 IDE 构建入口。
    beforeVariants { variant ->
        variant.enable = variant.buildType == "den" || variant.buildType in channelRanks
    }
    onVariants { variant ->
        val channel = variant.buildType ?: error("VersionConfigTester: 缺少构建渠道")
        variant.outputs.forEach { output ->
            // AGP 9 新 Variant API 移除了 APK 改名能力（issuetracker.google.com/issues/480062612），
            // 官方未补前暂用 impl 类；升级 AGP 时需回归此块。
            val impl = output as? VariantOutputImpl
                ?: error("VersionConfigTester: 当前 AGP 不支持 APK 命名，请更新发布配置")
            val abi = impl.filters.firstOrNull {
                it.filterType == FilterConfiguration.FilterType.ABI
            }?.identifier ?: "universal"
            impl.versionCode.set(if (channel == "den") denVersionCode else channelVersionCode(channel))
            val version = "${impl.versionName.get()}-${impl.versionCode.get()}"
            impl.outputFileName.set("Badger-$version-$channel-$abi.apk")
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

    add("denImplementation", libs.compose.ui.tooling)
    add("denImplementation", libs.compose.ui.test.manifest)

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
