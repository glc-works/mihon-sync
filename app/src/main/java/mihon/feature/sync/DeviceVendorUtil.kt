package mihon.feature.sync

import android.os.Build

/**
 * Detects Huawei/Honor EMUI and HarmonyOS 2-4 (AOSP) devices so sync settings can surface
 * App Launch / battery optimization guidance and avoid Custom Tabs assumptions when Chrome is absent.
 */
object DeviceVendorUtil {

    fun isHuaweiOrHonor(): Boolean = isHuaweiOrHonor(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        harmonyPlatformVersion = readSystemProperty("hw_sc.build.platform.version"),
        emuiVersion = readSystemProperty("ro.build.version.emui"),
    )

    internal fun isHuaweiOrHonor(
        manufacturer: String,
        brand: String,
        harmonyPlatformVersion: String?,
        emuiVersion: String?,
    ): Boolean {
        val m = manufacturer.trim().lowercase()
        val b = brand.trim().lowercase()
        if (m in HUAWEI_VENDORS || b in HUAWEI_VENDORS) return true
        if (!harmonyPlatformVersion.isNullOrBlank()) return true
        if (!emuiVersion.isNullOrBlank()) return true
        return false
    }

    private fun readSystemProperty(key: String): String? = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java, String::class.java)
        (method.invoke(null, key, "") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private val HUAWEI_VENDORS = setOf("huawei", "honor")
}
