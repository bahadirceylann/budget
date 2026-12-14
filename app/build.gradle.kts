import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
    alias(libs.plugins.android.kmp.library)
}

/** Sürüm tek kaynaktan: kök klasördeki version.xcconfig (Xcode da onu okur). */
val versionFile = rootProject.file("version.xcconfig")
val versionInfo: Map<String, String> = versionFile.readLines()
    .mapNotNull { Regex("""^\s*([A-Z_]+)\s*=\s*(\S+)\s*$""").find(it)?.destructured?.let { (k, v) -> k to v } }.toMap()
val appVersion = versionInfo.getValue("MARKETING_VERSION")
val appBuild = versionInfo.getValue("CURRENT_PROJECT_VERSION").toInt()

val generateBuildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildInfo/kotlin")
    inputs.file(versionFile)
    outputs.dir(out)
    doLast {
        val f = out.get().file("erp/app/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            "package erp.app\n\n" +
                "// version.xcconfig dosyasından üretilir; elle değiştirmeyin.\n" +
                "const val APP_VERSION = \"$appVersion\"\n" +
                "const val APP_BUILD = $appBuild\n"
        )
    }
}

kotlin {
    jvmToolchain(21)
    // Uyarılar derlemeyi durdurur: kullanımdan kalkan API'ler ve yok sayılan sonuçlar birikmesin (denetim raporu 6.4)
    compilerOptions { allWarningsAsErrors.set(true) }
    jvm("desktop")
    android {
        namespace = "erp.app"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 26
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { t ->
        t.binaries.framework {
            baseName = "BudgetApp"
            isStatic = true
        }
        // Kotlin/Native 2.5.0: klasör yolunda "ş" gibi ASCII olmayan harf varsa modülün kendi kodu framework
        // başlığına aktarılmıyor. iOS ara çıktısı (klib) bu yüzden ASCII bir önbellek klasörüne yazılır.
        t.compilations.getByName("main").compileTaskProvider.configure {
            (this as org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile).destinationDirectory
                .set(File(System.getProperty("user.home"), "Library/Caches/Budget/klib/${t.name}"))
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateBuildInfo.map { layout.buildDirectory.dir("generated/buildInfo/kotlin").get() })
        }
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
        }
        val desktopTest by getting {
            dependencies { implementation(kotlin("test")) }
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
    }
}

configurations.configureEach { exclude(group = "org.xerial", module = "sqlite-jdbc") }

compose.desktop {
    application {
        mainClass = "erp.app.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "Budget"
            // Mac paketleyicisi 0 ile başlayan sürümü kabul etmez: sürüm 1.0'a ulaşana dek paket sürümü
            // 1.0.<derleme numarası>. Uygulama içinde (Ayarlar) her zaman asıl sürüm gösterilir.
            packageVersion = if (appVersion.substringBefore('.').toInt() > 0) appVersion else "1.0.$appBuild"
            description = "Kişisel bütçe ve kredi kartı takibi"
            // SQLite sürücüsü, Keychain erişimi (ProcessBuilder) ve PDF okuma için gereken JDK modülleri
            modules("java.sql", "java.naming", "jdk.unsupported", "java.management")
            macOS {
                bundleID = "app.kisisel.erp"
                dockName = "Budget"
                iconFile.set(project.file("icons/Budget.icns"))
            }
        }
    }
}

tasks.register<JavaExec>("snapshot") {
    group = "verification"
    description = "Ekranları PNG olarak çizer (geliştirme aracı)."
    val main = kotlin.targets.getByName("desktop").compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("erp.app.SnapshotKt")
    args(
        project.findProperty("out")?.toString() ?: layout.buildDirectory.dir("snapshots").get().asFile.path,
        project.findProperty("theme")?.toString() ?: "system",
        *listOfNotNull(project.findProperty("demo")?.toString()).toTypedArray(),
    )
}

tasks.register<JavaExec>("iconset") {
    group = "build"
    description = "Uygulama simgesini .iconset olarak çizer (sonra: iconutil -c icns)."
    val main = kotlin.targets.getByName("desktop").compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("erp.app.IconGenKt")
    args(layout.buildDirectory.dir("Budget.iconset").get().asFile.path)
}

tasks.register<JavaExec>("devMain") {
    group = "verification"
    description = "Geliştirme amaçlı küçük araçları çalıştırır: -Pmain=erp.app.DevDumpKt"
    val main = kotlin.targets.getByName("desktop").compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set(project.findProperty("main")?.toString() ?: "erp.app.DevDumpKt")
}


