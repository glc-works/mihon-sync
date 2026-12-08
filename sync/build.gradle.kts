plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.metro)
}

fun syncConfig(envKey: String, propKey: String, default: String): String {
    val raw = System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(propKey) as? String)?.takeIf { it.isNotBlank() }
        ?: default
    return raw.replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "mihon.sync"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField(
            "String",
            "GLC_OIDC_ISSUER",
            "\"${syncConfig("GLC_OIDC_ISSUER", "glc.oidc.issuer", "https://account.glcode.id")}\"",
        )
        buildConfigField(
            "String",
            "GLC_PANEL_URL",
            "\"${syncConfig("GLC_PANEL_URL", "glc.panel.url", "https://panel.glcode.id")}\"",
        )
        buildConfigField(
            "String",
            "GLC_OIDC_CLIENT_ID",
            "\"${syncConfig("GLC_OIDC_CLIENT_ID", "glc.oidc.clientId", "efd3f074-59f4-438c-baa0-c29c6ef71fcf")}\"",
        )
        buildConfigField(
            "String",
            "GLC_REMOTE_PREFIX",
            "\"${syncConfig("GLC_REMOTE_PREFIX", "glc.remote.prefix", "MihonSync")}\"",
        )
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

dependencies {
    implementation(projects.sourceApi)
    implementation(projects.core.common)
    implementation(projects.core.metro)
    implementation(projects.domain)
    implementation(projects.data)
    implementation(projects.i18nFork)

    implementation(libs.metro.runtime)
    implementation(libs.bundles.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)
    implementation(libs.okhttp.core)
    implementation(libs.okio)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.androidx.work)
    implementation(libs.logcat)
    api(fork.androidx.browser)

    testImplementation(libs.bundles.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(fork.androidx.sqlite.bundled.jvm)
    testRuntimeOnly(libs.junit.platform.launcher)
}
