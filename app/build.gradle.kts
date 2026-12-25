plugins { id("com.android.application") }

android {
    namespace = "pl.tymon.pilotmibox"
    compileSdk = 37

    defaultConfig {
        applicationId = "pl.tymon.pilotmibox"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    // Staly klucz testowy: dzieki niemu nowe wersje instaluja sie na stare.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
