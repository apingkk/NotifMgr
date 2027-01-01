plugins {
    id("com.android.application") version "9.5.3"
    // Compose 编译器插件：声明后 Gradle 自动把 KGP 对齐到该版本（官方 migrate-to-built-in-kotlin 文档）
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    // 静态检查（只开复杂度 / 大文件类规则，baseline 冻结现存问题，CI 只拦新增）
    id("dev.detekt") version "2.0.0-alpha.8"
}

// 发布签名材料在仓库外：默认 ../NotifMgr-signing，可用 NOTIFMGR_SIGNING_DIR 覆盖
val signingDir: File = (System.getenv("NOTIFMGR_SIGNING_DIR") ?: "../NotifMgr-signing")
    .let { rootProject.file(it) }
val releaseKs: File = File(signingDir, "notifmgr.jks")
val releasePwFile: File = File(signingDir, "password.txt")
val hasReleaseKey: Boolean = releaseKs.exists() && releasePwFile.exists()

android {
    namespace = "com.eta.notifmgr"
    // Compose 1.13 / core 1.19 要求 compileSdk >= 37.1（targetSdk 仍是 36）
    compileSdk = 37
    compileSdkMinor = 1
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.eta.notifmgr"
        minSdk = 26
        targetSdk = 36
        // versionCode / versionName 仍写在 AndroidManifest.xml 里，不在这里重复
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            java.setSrcDirs(listOf("src"))
            kotlin.setSrcDirs(listOf("src"))
            res.setSrcDirs(listOf("res"))
        }
        // 单元测试放仓库根的 test/（默认的 src/test 会落在主源码 src/ 里）
        getByName("test") {
            java.setSrcDirs(listOf("test"))
            kotlin.setSrcDirs(listOf("test"))
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseKs
                storePassword = System.getenv("KS_PASS") ?: releasePwFile.readText().trim()
                keyPassword = System.getenv("KS_KEY_PASS") ?: storePassword
                keyAlias = System.getenv("KS_ALIAS") ?: "notifmgr"
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 有发布签名材料才签；没有就不签（产出 unsigned APK），绝不静默回退到 debug 签名
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // AGP 自带的 debug 签名（~/.android/debug.keystore），不用 build.sh 的 .debug.keystore
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

// AGP 9 内建 Kotlin（不再需要 kotlin-android 插件），jvmTarget 跟 compileOptions 默认对齐

dependencies {
    // Shizuku API：tools/get-shizuku-jars.sh 下载到 .shizuku/
    implementation(fileTree(".shizuku") { include("*-classes.jar") })

    // Compose Material 3（目前只有 AboutActivity 试点使用）
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")

    // 下拉刷新（通知 / 运行中两个一级页面）
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")

    // 单元测试（纯 JVM；org.json 在单测里用真实实现，不然 android.jar 的是桩）
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}


// detekt：源码在仓库根的 src/（AGP 用 sourceSets 指过去），detekt 要单独指。
// 配置只开复杂度 / 大文件类规则（config/detekt/detekt.yml），现存问题冻结在 baseline，CI 只拦新增。
detekt {
    buildUponDefaultConfig = false
    config.setFrom(files("config/detekt/detekt.yml"))
    baseline = file("config/detekt/baseline.xml")
    // 只扫正式源码，不扫 test/（测试写长一点不算结构膨胀）
    source.setFrom(files("src"))
}

// detekt 2.0 的 Kotlin 编译器不认 JDK 25（Gradle 本机跑在 25 上），jvmTarget 显式给 17
tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    jvmTarget = "17"
    reports {
        checkstyle.required.set(false)
        html.required.set(false)
        sarif.required.set(false)
        markdown.required.set(false)
    }
}

tasks.withType<dev.detekt.gradle.DetektCreateBaselineTask>().configureEach {
    jvmTarget = "17"
}

// 把 release 产物复制到项目根，沿用旧的产物名方便脚本/说明
androidComponents {
    onVariants(selector().all()) { variant ->
        val name = variant.name // debug / release
        val outName = if (name == "release") "NotifMgr-release.apk" else "NotifMgr-debug.apk"
        val cap = name.replaceFirstChar { it.uppercase() }
        tasks.register("export$cap") {
            dependsOn("assemble$cap")
            doLast {
                if (name == "release" && !hasReleaseKey) {
                    throw GradleException(
                        "发布签名材料缺失（缺 ${releaseKs.path} 或 password.txt）。\n" +
                            "用环境变量 NOTIFMGR_SIGNING_DIR / KS_PASS / KS_KEY_PASS 指定，或在 ../NotifMgr-signing 放好材料。\n" +
                            "拒绝导出没签名的 release 包。"
                    )
                }
                val dir = layout.buildDirectory.dir("outputs/apk/$name").get().asFile
                val apk = dir.listFiles()?.firstOrNull { it.name.endsWith("-$name.apk") }
                    ?: error("找不到 $name APK（$dir）")
                apk.copyTo(File(layout.projectDirectory.asFile, outName), overwrite = true)
                // 用户规则：发到 GitHub Release 的下载文件名末尾要带版本号（NotifMgr-v1.1.7.apk）
                val ver = Regex("android:versionName=\"([^\"]+)\"").find(
                    File(layout.projectDirectory.asFile, "AndroidManifest.xml").readText()
                )?.groupValues?.get(1) ?: "x"
                val verName = if (name == "release") "NotifMgr-v$ver.apk" else "NotifMgr-v$ver-debug.apk"
                apk.copyTo(File(layout.projectDirectory.asFile, verName), overwrite = true)
                println("导出 $outName + $verName（${apk.length() / 1024} KB）")
            }
        }
    }
}
