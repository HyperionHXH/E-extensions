import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

android {
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    sourceSets.named("test") {
        java.directories.clear()
        kotlin.directories.clear()
        kotlin.directories.add("test")
    }
}

dependencies {
    testImplementation(libs.bundles.common)
    testImplementation(libs.tachiyomi.lib.v16)
    testImplementation(libs.junit)
}

tasks.matching { it.name == "kspDebugUnitTestKotlin" }.configureEach {
    enabled = false
}

keiyoushi {
    name = "E-Hentai"
    versionCode = 38
    contentWarning = ContentWarning.NSFW
    libVersion = "1.6"
    source {
        lang = "en"
        baseUrl {
            mirrors(
                "E-Hentai" to "https://e-hentai.org",
                "ExHentai" to "https://exhentai.org",
            )
        }
    }
}
