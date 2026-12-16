import java.net.URI
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoReport

buildscript {
    if (System.getenv("DS_CRASHLYTICS_BUILD") == "true") {
        repositories { google(); mavenCentral() }
        dependencies { classpath("com.google.firebase:firebase-crashlytics-gradle:3.0.6") }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    jacoco
}

val crashlyticsBuild = System.getenv("DS_CRASHLYTICS_BUILD") == "true"
if (crashlyticsBuild) apply(plugin = "com.google.firebase.crashlytics")

fun serviceUrl(property: String, fallback: String = ""): String =
    providers.gradleProperty(property).orElse(providers.environmentVariable(property))
        .getOrElse(fallback).trim().let { if (it.isEmpty()) it else it.trimEnd('/') + "/" }

fun quoted(value: String): String = "\""+ value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "cl.duoc.deepsource"
    compileSdk = 35

    defaultConfig {
        applicationId = "cl.duoc.deepsource"
        minSdk = 24
        targetSdk = 35
        versionCode = 5
        versionName = "1.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
    sourceSets.getByName("test").resources.srcDir("$projectDir/schemas")
    sourceSets.getByName("test").java.srcDir("src/testFixtures/kotlin")
    sourceSets.getByName("androidTest").java.srcDir("src/testFixtures/kotlin")
    testOptions.unitTests.isIncludeAndroidResources = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true

    }

    kotlinOptions {
        jvmTarget = "17"
    }

    val signingValues = listOf("DS_RELEASE_STORE_FILE", "DS_RELEASE_STORE_PASSWORD",
        "DS_RELEASE_KEY_ALIAS", "DS_RELEASE_KEY_PASSWORD").map { providers.environmentVariable(it).orNull }
    val useCrashlytics = System.getenv("DS_RELEASE_CRASHLYTICS_COLLECTION") == "true"
    require(!useCrashlytics || crashlyticsBuild) { "Crashlytics requiere el plugin de compilación y su ID de build." }
    if (signingValues.all { !it.isNullOrBlank() }) {
        for (field in listOf("AUTH_PROJECT", "AUTH_APP_ID", "AUTH_API_KEY", "ENDPOINT_VERIFY_KEY")) {
            val setting = "DS_RELEASE_$field"
            require(!providers.gradleProperty(setting).orElse(providers.environmentVariable(setting)).orNull.isNullOrBlank()) {
                "Falta $setting para firmar release."
            }
        }
        signingConfigs.create("ev4Release") {
            storeFile = file(signingValues[0]!!)
            storePassword = signingValues[1]
            keyAlias = signingValues[2]
            keyPassword = signingValues[3]
        }
    }
    buildTypes {
        debug {
            buildConfigField("String", "AUTH_PROJECT", quoted("demo-deepsource"))
            buildConfigField("String", "AUTH_APP_ID", quoted("1:123456789:android:deepsource"))
            buildConfigField("String", "AUTH_API_KEY", quoted("emulator-key"))
            val emulatorHost = providers.gradleProperty("DS_AUTH_EMULATOR_HOST").getOrElse("10.0.2.2")
            require(emulatorHost in listOf("10.0.2.2", "127.0.0.1", "localhost")) { "Auth Emulator requiere loopback." }
            buildConfigField("String", "AUTH_EMULATOR_HOST", quoted(emulatorHost))
            for ((field, fallback) in mapOf("PROJECTS_URL" to "http://10.0.2.2:8081/", "TASKS_URL" to "http://10.0.2.2:8082/")) {
                val url = serviceUrl("DS_DEBUG_$field", fallback)
                val uri = URI(url)
                require(uri.host in listOf("10.0.2.2", "127.0.0.1", "localhost") && uri.userInfo == null &&
                    uri.rawQuery == null && uri.rawFragment == null && uri.scheme in listOf("http", "https")) {
                    "Debug requiere URL separadas del entorno real."
                }
                buildConfigField("String", field, quoted(url))
            }
        }
        release {
            for (field in listOf("AUTH_PROJECT", "AUTH_APP_ID", "AUTH_API_KEY")) {
                val property = "DS_RELEASE_$field"
                val value = providers.gradleProperty(property).orElse(providers.environmentVariable(property)).getOrElse("")
                if (field == "AUTH_PROJECT") require(!value.startsWith("demo-")) { "Release requiere un proyecto real." }
                buildConfigField("String", field, quoted(value))
            }
            buildConfigField("String", "AUTH_EMULATOR_HOST", quoted(""))
            val endpointKey = providers.gradleProperty("DS_RELEASE_ENDPOINT_VERIFY_KEY")
                .orElse(providers.environmentVariable("DS_RELEASE_ENDPOINT_VERIFY_KEY")).getOrElse("")
            if (endpointKey.isNotEmpty()) {
                val der = Base64.getDecoder().decode(endpointKey)
                val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der)) as ECPublicKey
                require(publicKey.params.curve.field.fieldSize == 256) { "La firma de destinos requiere una clave EC P-256." }
            }
            buildConfigField("String", "ENDPOINT_VERIFY_KEY", quoted(endpointKey))
            val cloudRunUrls = listOf("PROJECTS", "TASKS").associateWith { service ->
                val property = "DS_RELEASE_CLOUD_RUN_${service}_URL"
                providers.gradleProperty(property).orElse(providers.environmentVariable(property)).getOrElse("")
            }
            val dnsLabel = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
            val cloudRunUrl = Regex("https://$dnsLabel(?:\\.$dnsLabel)?\\.run\\.app/")
            require(cloudRunUrls.values.all { it.isEmpty() } ||
                (cloudRunUrls.values.all(cloudRunUrl::matches) && cloudRunUrls.values.toSet().size == 2)) {
                "Configura dos URL HTTPS canónicas y distintas de Cloud Run, o deja ambas vacías."
            }
            for ((service, url) in cloudRunUrls) {
                buildConfigField("String", "CLOUD_RUN_${service}_URL", quoted(url))
            }
            buildConfigField("boolean", "CRASHLYTICS_READY", crashlyticsBuild.toString())
            buildConfigField("boolean", "CRASHLYTICS_OPT_IN",
                useCrashlytics.toString())
            if (!crashlyticsBuild) resValue("bool", "com.crashlytics.RequireBuildId", "false")
            signingConfig = signingConfigs.findByName("ev4Release")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(platform("com.google.firebase:firebase-bom:34.5.0"))
    implementation("com.google.firebase:firebase-auth")
    releaseImplementation("com.google.firebase:firebase-appcheck-playintegrity")
    releaseImplementation("com.google.firebase:firebase-messaging")
    releaseImplementation("com.google.firebase:firebase-config")
    releaseImplementation("com.google.firebase:firebase-crashlytics")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp)
    ksp(libs.androidx.room.compiler)
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    implementation("androidx.core:core-splashscreen:1.0.1")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }.configureEach {
    val sdkDirectory = providers.gradleProperty("DS_ROBOLECTRIC_SDK_DIR").orNull
    if (sdkDirectory != null) {
        systemProperty("robolectric.dependency.dir", file(sdkDirectory).absolutePath)
        systemProperty("robolectric.offline", "true")
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    } else {
        systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    }
    extensions.configure<JacocoTaskExtension> {
        // Robolectric's sandbox may load application classes without a code-source URL.
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

tasks.register<JacocoReport>("ev4UnitCoverage") {
    group = "verification"
    description = "Genera la cobertura JVM de todo el código Android debug."
    dependsOn("testDebugUnitTest")
    executionData(layout.buildDirectory.file("jacoco/testDebugUnitTest.exec"))
    classDirectories.setFrom(
        layout.buildDirectory.dir("tmp/kotlin-classes/debug"),
        layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes")
    )
    sourceDirectories.setFrom(files("src/main/java"))
    reports {
        xml.required.set(true)
        html.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/coverage/test/debug/report.xml"))
        html.outputLocation.set(layout.buildDirectory.dir("reports/coverage/test/debug"))
    }
}
