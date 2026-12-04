package mihon.feature.sync

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DeviceVendorUtilTest {

    @Test
    fun `detects Huawei, Honor, HarmonyOS, and EMUI devices accurately`() {
        DeviceVendorUtil.isHuaweiOrHonor("HUAWEI", "HUAWEI", null, null) shouldBe true
        DeviceVendorUtil.isHuaweiOrHonor("Honor", "HONOR", null, null) shouldBe true
        DeviceVendorUtil.isHuaweiOrHonor("Generic", "Generic", "4.0.0", null) shouldBe true
        DeviceVendorUtil.isHuaweiOrHonor("Generic", "Generic", null, "EmotionUI_12.0.0") shouldBe true
    }

    @Test
    fun `does not flag non-Huawei Android devices`() {
        DeviceVendorUtil.isHuaweiOrHonor("Google", "google", null, null) shouldBe false
        DeviceVendorUtil.isHuaweiOrHonor("samsung", "samsung", "", "") shouldBe false
        DeviceVendorUtil.isHuaweiOrHonor("Xiaomi", "Redmi", "   ", "   ") shouldBe false
    }
}
