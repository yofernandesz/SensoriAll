plugins {
    alias(libs.plugins.android.application)
}

// Aqui configuro como o módulo Android é compilado e qual aplicativo será instalado.
android {
    namespace = "com.example.sensoriall"
    // compileSdk define as APIs disponíveis na compilação; minSdk define a versão mínima para instalar.
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.sensoriall"
        minSdk = 27
        // targetSdk indica a versão do Android cujas regras de comportamento o app declara seguir.
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // Este runner executa os testes de androidTest no aparelho ou emulador.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // Defino a compatibilidade do código Java gerado; isso não escolhe o JDK que executa o Gradle.
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// implementation vai para o app; testImplementation é para testes locais e androidTestImplementation para os do Android.
dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
