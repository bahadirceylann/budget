plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "erp.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "tr.kisiselerp.app"
        minSdk = 26
        targetSdk = 37
        // Sürüm tek kaynaktan: kök klasördeki version.xcconfig
        val v = rootProject.file("version.xcconfig").readLines()
            .mapNotNull { Regex("""^\s*([A-Z_]+)\s*=\s*(\S+)\s*$""").find(it)?.destructured?.let { (k, x) -> k to x } }.toMap()
        versionCode = v.getValue("CURRENT_PROJECT_VERSION").toInt()
        versionName = v.getValue("MARKETING_VERSION")
    }
    // Inter yazı tipi: masaüstündeki dosyalar (assets/fonts) kopyalanmadan kullanılır
    sourceSets.getByName("main").assets.directories.add(rootProject.file("app/src/desktopMain/resources").path)
    // Dağıtım imzası: anahtar repoda durmaz. Yolu BUDGET_KEYSTORE (varsayılan ~/budget-imza/budget-release.jks),
    // parolası BUDGET_KEYSTORE_PASSWORD ya da macOS Anahtar Zinciri'ndeki "budget-android-keystore" kaydı.
    // Anahtar yoksa release paketi imzasız üretilir (dağıtılamaz); debug derlemesi etkilenmez.
    val keystore = file(System.getenv("BUDGET_KEYSTORE") ?: "${System.getProperty("user.home")}/budget-imza/budget-release.jks")
    val keystorePassword: String? by lazy {
        System.getenv("BUDGET_KEYSTORE_PASSWORD") ?: runCatching {
            providers.exec {
                commandLine("security", "find-generic-password", "-s", "budget-android-keystore", "-w")
                isIgnoreExitValue = true
            }.standardOutput.asText.get().trim().ifEmpty { null }
        }.getOrNull()
    }
    signingConfigs {
        if (keystore.exists()) create("release") {
            storeFile = keystore
            storePassword = keystorePassword
            keyAlias = "budget"
            keyPassword = keystorePassword
        }
    }
    buildTypes {
        release {
            // Kod küçültme ve kullanılmayan kaynakların atılması: daha küçük ve hızlı uygulama
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
                ?: logger.warn("Budget: imza anahtarı bulunamadı ($keystore); release paketi imzasız üretilecek.")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":app"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.pdfbox.android)
}
