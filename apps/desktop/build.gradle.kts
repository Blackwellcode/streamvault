import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

group = "io.github.blackwellcode.streamvault"
// Release builds pass the version of the Git tag: -PappVersion=1.2.3
version = providers.gradleProperty("appVersion").getOrElse("0.4.2")

kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors.set(false)
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.vlcj)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.viewmodel.compose)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}

// resources/ is not in the repo: without the VLC files, a package would silently be created that only runs with VLC installed.
val checkBundledVlc = tasks.register("checkBundledVlc") {
    val libvlc = layout.projectDirectory.file("resources/windows/vlc/libvlc.dll").asFile
    val libvlccore = layout.projectDirectory.file("resources/windows/vlc/libvlccore.dll").asFile
    val cacheGen = layout.projectDirectory.file("resources/windows/vlc/vlc-cache-gen.exe").asFile
    val avcodecPlugin = layout.projectDirectory.file("resources/windows/vlc/plugins/codec/libavcodec_plugin.dll").asFile
    val gplText = layout.projectDirectory.file("resources/windows/COPYING-GPLv3.txt").asFile
    doLast {
        listOf(libvlc, libvlccore, cacheGen, avcodecPlugin, gplText).firstOrNull { !it.isFile }?.let {
            throw GradleException("File missing from the package, run scripts/vlc-bundle.ps1: $it")
        }
    }
}
tasks.matching { it.name in setOf("createDistributable", "packageMsi", "packageExe") }.configureEach { dependsOn(checkBundledVlc) }

// Copying changes the file times; VLC then discards its plugin cache and loads every plugin individually (several seconds).
tasks.matching { it.name == "createDistributable" }.configureEach {
    val vlcDir = layout.buildDirectory.dir("compose/binaries/main/app/StreamVault/app/resources/vlc")
    doLast {
        val dir = vlcDir.get().asFile
        val process = ProcessBuilder(File(dir, "vlc-cache-gen.exe").path, File(dir, "plugins").path)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor() != 0) throw GradleException("VLC plugin cache was not created: $output")
    }
}

compose.desktop {
    application {
        mainClass = "io.github.blackwellcode.streamvault.desktop.MainKt"
        // The app needs around 60 MB of Java memory; without a limit the JVM would take up to a quarter of the RAM.
        jvmArgs("-Xmx1g", "-XX:MaxHeapFreeRatio=40", "-XX:MinHeapFreeRatio=20")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "StreamVault"
            packageVersion = project.version.toString()
            vendor = "Blackwell Code"
            description = "StreamVault for Windows"
            licenseFile.set(project.file("packaging/NOTICE.txt"))
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            // jdk.localedata: without it the packaged app only knows US number and date formats.
            modules("java.net.http", "jdk.httpserver", "java.naming", "jdk.crypto.ec", "jdk.localedata")
            windows {
                menuGroup = "StreamVault"
                // Installs into the user profile: no administrator rights needed.
                perUserInstall = true
                upgradeUuid = "7d2b1c64-93ce-4f0a-b1d7-5e8a40c9f216"
                shortcut = true
                dirChooser = true
                iconFile.set(project.file("packaging/streamvault.ico"))
            }
        }
    }
}

tasks.withType<Test> {
    // Without a screen: tests must not open windows or browser tabs.
    systemProperty("java.awt.headless", "true")
    // Keep logs and data out of the installed app's folder; only the opt-in live tests need its sign-in.
    if (System.getenv("STREAMVAULT_LIVE") != "1") {
        environment("LOCALAPPDATA", layout.buildDirectory.dir("test-localappdata").get().asFile.path)
    }
}
