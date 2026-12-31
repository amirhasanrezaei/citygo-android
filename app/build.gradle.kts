plugins {
    id("com.google.devtools.ksp")
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.citygo.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.citygo.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resValue("string", "fcm_app_id", providers.gradleProperty("citygoFcmAppId").orElse("").get())
        resValue("string", "fcm_api_key", providers.gradleProperty("citygoFcmApiKey").orElse("").get())
        resValue("string", "fcm_project_id", providers.gradleProperty("citygoFcmProjectId").orElse("").get())
        resValue("string", "fcm_sender_id", providers.gradleProperty("citygoFcmSenderId").orElse("").get())
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0-phase1"
    }
    buildTypes {
        debug { buildConfigField("String", "DEFAULT_ORIGIN", "\"http://127.0.0.1:8080\"") }
        release { buildConfigField("String", "DEFAULT_ORIGIN", "\"\"") }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
ksp { arg("room.schemaLocation", file("schemas").path) }
dependencies {
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("io.insert-koin:koin-android:4.0.4")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    implementation("androidx.room:room-paging:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.paging:paging-compose:3.3.6")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.firebase:firebase-messaging:24.1.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.7.5")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.7.5")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3:1.3.1")
}
