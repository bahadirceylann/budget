plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.android.kmp.library)
}

kotlin {
    jvmToolchain(21)
    // Uyarılar derlemeyi durdurur: kullanımdan kalkan API'ler ve yok sayılan sonuçlar birikmesin (denetim raporu 6.4)
    compilerOptions { allWarningsAsErrors.set(true) }
    jvm()
    iosArm64()
    iosSimulatorArm64()
    android {
        namespace = "erp.core"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 26
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(libs.pdfbox)
            // SQLDelight'ın JDBC sürücüsü; standart SQLite yerine şifreleme destekli sürüm kullanılır
            api(libs.sqldelight.driver)
            api(libs.sqlite.mc)
        }
    }
}

// Standart (şifresiz) SQLite sürücüsü hiçbir yere girmesin: aynı paket adlarını kullanıyorlar
configurations.configureEach { exclude(group = "org.xerial", module = "sqlite-jdbc") }

sqldelight {
    databases {
        create("ErpDatabase") {
            packageName.set("erp.core.db")
        }
    }
}

tasks.withType<Test>().configureEach {
    listOf("dump.in", "dump.out", "statements.dir", "ai.groups", "ai.only").forEach { key ->
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
    // Gerçek belgelerin yapay zekâyla okunması (RealAiDocumentsTest) için anahtar yalnızca ortamdan gelir
    System.getenv("OPENROUTER_API_KEY")?.let { environment("OPENROUTER_API_KEY", it) }
}
