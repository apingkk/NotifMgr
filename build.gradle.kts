plugins {
    id("com.android.application") version "9.5.3"
}

// 发布签名材料在仓库外：默认 ../NotifMgr-signing，可用 NOTIFMGR_SIGNING_DIR 覆盖
val signingDir: File = (System.getenv("NOTIFMGR_SIGNING_DIR") ?: "../NotifMgr-signing")
    .let { rootProject.file(it) }
val releaseKs: File = File(signingDir, "notifmgr.jks")
val releasePwFile: File = File(signingDir, "password.txt")
val hasReleaseKey: Boolean = releaseKs.exists() && releasePwFile.exists()

android {
    namespace = "com.eta.notifmgr"
    compileSdk = 36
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
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
        debug {
            // AGP 自带的 debug 签名（~/.android/debug.keystore），不用 build.sh 的 .debug.keystore
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// AGP 9 内建 Kotlin（不再需要 kotlin-android 插件），jvmTarget 跟 compileOptions 默认对齐

dependencies {
    // Shizuku API：tools/get-shizuku-jars.sh 下载到 .shizuku/
    implementation(fileTree(".shizuku") { include("*-classes.jar") })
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
                val dir = layout.buildDirectory.dir("outputs/apk/$name").get().asFile
                val apk = dir.listFiles()?.firstOrNull { it.name.endsWith("-$name.apk") }
                    ?: error("找不到 $name APK（$dir）")
                apk.copyTo(File(layout.projectDirectory.asFile, outName), overwrite = true)
                println("导出 $outName（${apk.length() / 1024} KB）")
            }
        }
    }
}
