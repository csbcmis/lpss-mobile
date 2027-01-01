import java.time.LocalDate
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// 後端位址與 IDP 密鑰放 local.properties（不進 git），原始碼依 AGPL 會交給拿到 APK 的人。需要的鍵見 README.md
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun localString(key: String) = "\"" + localProperties.getProperty(key, "").trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** 版本＝建置日期。用 ValueSource 讀日期，configuration cache 才會隔天重算。 */
abstract class BuildDate : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = LocalDate.now().toString().replace('-', '.')
}

/** 建置當時最後一次 commit 的代號 */
val gitCommit = providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()

/** 把 repo 根目錄的授權檔放進 assets，給 App 的授權頁顯示；內容只維護一份。 */
abstract class CopyLicenses : DefaultTask() {
    @get:InputFiles
    abstract val licenses: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(licenses)
            into(outputDir)
        }
    }
}

androidComponents.onVariants { variant ->
    val copy = tasks.register<CopyLicenses>("copyLicenses${variant.name.replaceFirstChar(Char::uppercase)}") {
        licenses.from(rootProject.file("LICENSE"), rootProject.file("THIRD_PARTY_NOTICES.md"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(copy, CopyLicenses::outputDir)
}

android {
    namespace = "org.lpss.mobile"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "org.lpss.mobile"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = providers.of(BuildDate::class) {}.get()

        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
        // 錄影、影片重播、實測數據與明碼的實測紀錄，只有測試版有
        buildConfigField("boolean", "TEST_TOOLS", "false")

        buildConfigField("String", "API_URL", localString("lpss.apiUrl"))
        buildConfigField("String", "IDP_URL", localString("lpss.idpUrl"))
        buildConfigField("String", "IDP_CLIENT_ID", localString("lpss.idpClientId"))
        buildConfigField("String", "IDP_CLIENT_SECRET", localString("lpss.idpClientSecret"))
        buildConfigField("String", "CERT_SHA256", localString("lpss.certSha256"))
        buildConfigField("String", "LOGIN_ACCOUNT", localString("lpss.loginAccount"))
        buildConfigField("String", "LOGIN_PASSWORD", localString("lpss.loginPassword"))

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("lpss.isolatedTest").isPresent) {
                applicationIdSuffix = ".isolatedtest"
                buildConfigField("String", "API_URL", "\"\"")
            }
            // 模擬器沒有 NFC、登不進正式版；要看正式版登入後的樣子，用 -Plpss.testTools=false 建置 Debug 版
            buildConfigField("boolean", "TEST_TOOLS", providers.gradleProperty("lpss.testTools").getOrElse("true"))
        }
        release {
            // 只最佳化 androidx、kotlin 時，正式版一開就閃退（IllegalAccessError）；安裝檔大多是模型，關掉只多約 25 MB
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // 辨識模型要不壓縮，才能直接對應檔案載入（PlateAnalyzer.mapAsset）
    androidResources.noCompress += "onnx"
    // 單元測試沒有 android.util.Log，讓它回傳預設值而不是丟例外
    testOptions.unitTests.isReturnDefaultValues = true
}

ksp {
    arg("room.schemaLocation", file("schemas").absolutePath)
}

dependencies {
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    testImplementation(libs.coroutines.test)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.video)
    // 跑 assets/models 的車牌偵測與 OCR；模型不進 git，取得方式見 README.md
    implementation(libs.onnxruntime.android)
    testImplementation(libs.junit)
    // Android 內建的 org.json 在單元測試裡是空殼，要用真的
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
