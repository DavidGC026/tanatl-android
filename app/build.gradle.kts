plugins { id("com.android.application") }

android {
    namespace = "com.dvguzman.tanatl"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.dvguzman.tanatl"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        debug { versionNameSuffix = "-preview" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("preview") {
            initWith(getByName("release"))
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.hierynomus:smbj:0.15.0")
    implementation("com.hierynomus:sshj:0.50.0")
    implementation("org.slf4j:slf4j-nop:2.0.18")
    implementation("com.google.zxing:core:3.5.4")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-tls:5.5.1")
    testImplementation("junit:junit:4.13.2")
}
