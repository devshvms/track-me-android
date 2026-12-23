// TASK-453 (1.9.8 spike, draft only): a separate WebView probe app for the M12 engine bake-off.
// Own application id, debug-signed; it never touches TrackMe's install. Not part of any release.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "in.shvms.trackme.worldprobe"
    compileSdk = 36

    defaultConfig {
        applicationId = "in.shvms.trackme.worldprobe"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1-bakeoff"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
