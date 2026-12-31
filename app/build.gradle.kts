plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.drivealert"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.drivealert"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "0.1"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-service:2.8.2")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    testImplementation("junit:junit:4.13.2")
}

// Fetch the face model on first build.
val faceModel = file("src/main/assets/face_landmarker.task")
val downloadModel = tasks.register("downloadModel") {
    onlyIf { !faceModel.exists() }
    doLast {
        faceModel.parentFile.mkdirs()
        val url = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
        val part = file("$faceModel.part")
        uri(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        part.renameTo(faceModel)
    }
}
tasks.named("preBuild") { dependsOn(downloadModel) }
