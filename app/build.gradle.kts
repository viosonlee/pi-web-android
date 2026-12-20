import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 私有リポジトリの Releases に匿名でアクセスしない。更新元は配布側が指定する。
// Android's asset merger treats a final .gz as a directive to unpack/rename.
val highlightAssetPath = "highlight/pi-web-highlight-common-11.12.0.js.pack"
val updateFeedUrl = providers.gradleProperty("piwebUpdateFeedUrl").orElse("").get()
require(updateFeedUrl.isEmpty() || Regex("""https://[A-Za-z0-9._~:/%+-]+""").matches(updateFeedUrl)) {
    "piwebUpdateFeedUrl must be an HTTPS URL without embedded credentials"
}

android {
    namespace = "org.viosonlee.piweb"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "org.viosonlee.piweb"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "OFFLINE_HIGHLIGHT_ASSET", "\"$highlightAssetPath\"")
        versionCode = 10
        versionName = "0.3.3"
        manifestPlaceholders["appLabel"] = "PI WEB"
        buildConfigField("String", "UPDATE_FEED_URL", "\"$updateFeedUrl\"")
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "piweb"
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (!System.getenv("KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            if (!System.getenv("KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    testOptions.unitTests.isIncludeAndroidResources = true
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

// Verify the actual installed asset, not just the source file or Gradle's merged input.
androidComponents.onVariants { variant ->
    val taskSuffix = variant.name.replaceFirstChar { it.uppercaseChar() }
    val apkDirectory = variant.artifacts.get(SingleArtifact.APK)
    val expectedAsset = layout.projectDirectory.file("src/main/assets/$highlightAssetPath")
    val packagedPath = "assets/$highlightAssetPath"
    val verify = tasks.register("verify${taskSuffix}HighlightAsset") {
        inputs.dir(apkDirectory)
        inputs.file(expectedAsset)
        doLast {
            val apks = apkDirectory.get().asFile.listFiles { candidate ->
                candidate.isFile && candidate.extension == "apk"
            }.orEmpty()
            check(apks.isNotEmpty()) { "No APKs to verify for ${variant.name}" }
            val expected = expectedAsset.asFile.readBytes()
            for (apk in apks) {
                ZipFile(apk).use { contents ->
                    val entry = checkNotNull(contents.getEntry(packagedPath)) {
                        "Offline highlighter missing from ${apk.name}: $packagedPath"
                    }
                    val bytes = contents.getInputStream(entry).use { it.readNBytes(expected.size + 1) }
                    check(bytes.contentEquals(expected)) {
                        "Offline highlighter bytes differ in ${apk.name}: $packagedPath"
                    }
                }
            }
        }
    }
    val mermaidPaths = listOf(
        "index.html", "frame.html", "host.js", "host.css", "mermaid-engine.js.pack",
        "mermaid-engine.licenses.md", "PI-WEB-LICENSE",
    )
    val mermaidAssets = mermaidPaths.map { layout.projectDirectory.file("src/main/assets/mermaid/$it") }
    val verifyMermaid = tasks.register("verify${taskSuffix}MermaidAssets") {
        inputs.dir(apkDirectory)
        inputs.files(mermaidAssets)
        doLast {
            val apks = apkDirectory.get().asFile.listFiles { candidate ->
                candidate.isFile && candidate.extension == "apk"
            }.orEmpty()
            check(apks.isNotEmpty()) { "No APKs to verify for ${variant.name}" }
            apks.forEach { apk ->
                ZipFile(apk).use { contents ->
                    mermaidPaths.zip(mermaidAssets).forEach { (path, source) ->
                        val expected = source.asFile.readBytes()
                        val entry = checkNotNull(contents.getEntry("assets/mermaid/$path")) {
                            "Offline Mermaid asset is missing: $path"
                        }
                        val bytes = contents.getInputStream(entry).use { it.readNBytes(expected.size + 1) }
                        check(bytes.contentEquals(expected)) { "Offline Mermaid asset differs: $path" }
                    }
                }
            }
        }
    }
    tasks.matching { it.name == "assemble$taskSuffix" }.configureEach { dependsOn(verify, verifyMermaid) }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.work:work-testing:2.10.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
