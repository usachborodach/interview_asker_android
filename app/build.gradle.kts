plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.myquizapp"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.myquizapp"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")

    // Markwon — нативный Markdown → Spannable для View-based приложений
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("io.noties.markwon:ext-strikethrough:4.6.2")

    // Подсветка синтаксиса в блоках кода (Prism4j).
    // prism4j-languages — готовые грамматики (yaml, json, java, sql, …);
    // bash и python объявлены вручную в CodeGrammars.kt
    implementation("io.noties.markwon:syntax-highlight:4.6.2")
    implementation("ca.blarg:prism4j-languages:1.0.0")
}

// prism4j тянет annotations-java5, который дублирует классы из
// org.jetbrains:annotations (он приходит из kotlin-stdlib) — исключаем
configurations.all {
    exclude(group = "org.jetbrains", module = "annotations-java5")
}