plugins {
    id("com.android.application")
}

android {
    namespace = "com.justepub.reader"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.justepub.reader"
        minSdk = 19
        targetSdk = 37
        versionCode = 5
        versionName = "2.0"
        multiDexEnabled = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // Installable for local use. Keep the actual release variant unsigned.
        create("local") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    testOptions.unitTests.isIncludeAndroidResources = true
}

tasks.withType<Test>().configureEach {
    // Keep everyday builds light. Use -PtestSdks=24,25,... for the wider compatibility run.
    systemProperty("robolectric.enabledSdks", providers.gradleProperty("testSdks").getOrElse("24,28,33,37"))
    maxHeapSize = "2g"
    inputs.file(rootProject.file("samples/Night-Watch.epub"))
    providers.environmentVariable("JUSTEPUB_TEST_BOOKS").orNull?.takeIf { it.isNotBlank() }?.let { dir ->
        inputs.files(fileTree(dir) { include("*.epub") })
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.caverock:androidsvg-aar:1.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
