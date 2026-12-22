package com.glassagent.android.preview

import androidx.compose.runtime.Composable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import com.glassagent.android.ui.preview.PreviewAgent
import com.glassagent.android.ui.preview.PreviewChat
import com.glassagent.android.ui.preview.PreviewCode
import com.glassagent.android.ui.preview.PreviewDrawer
import com.glassagent.android.ui.preview.PreviewImage
import com.glassagent.android.ui.preview.PreviewModeMenu
import com.glassagent.android.ui.preview.PreviewSettingsKeyMode
import com.glassagent.android.ui.preview.PreviewSettingsLog
import com.glassagent.android.ui.preview.PreviewSettingsLook
import com.glassagent.android.ui.preview.PreviewSettingsModel
import com.glassagent.android.ui.preview.PreviewSettingsPc
import com.glassagent.android.ui.preview.PreviewSettingsPerm
import com.glassagent.android.ui.preview.PreviewSettingsSkills
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment

/**
 * Chụp các màn hình xem trước (ui/preview/GlassPreviews.kt) thành ảnh PNG, không cần điện thoại.
 * Chạy: gradle recordRoborazziDebug → ảnh ở app/build/outputs/roborazzi/.
 * Không có cờ record thì test chỉ dựng giao diện (vẫn bắt được lỗi crash khi vẽ).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp-hdpi")
class ScreenshotTest(private val name: String) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun capture() {
        // App có hiệu ứng chạy mãi (gợn sóng, vòng sáng...): dừng đồng hồ của Compose rồi tự cho chạy 1,5 giây,
        // nếu không bài test sẽ chờ giao diện "đứng yên" mãi mãi.
        // Robolectric mặc định không có bộ nhớ ngoài, khiến Environment.isExternalStorageManager() (tab Quyền) bị lỗi.
        ShadowEnvironment.addExternalDir("sdcard")
        compose.mainClock.autoAdvance = false
        compose.setContent { Screen(name) }
        compose.mainClock.advanceTimeBy(1_500)
        // Cuộn tới danh sách Sub-Agent (nằm dưới màn hình đầu).
        if (name.startsWith("13")) compose.onNodeWithText("Sub-Agent 3").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = listOf(
            "01-chat", "02-tao-anh", "03-agent", "04-code-web", "05-menu-che-do", "06-lich-su",
            "07-cai-dat-model", "08-cai-dat-ki-nang", "09-cai-dat-ket-noi-pc", "10-cai-dat-giao-dien",
            "11-cai-dat-nhat-ky", "12-cai-dat-quyen", "13-che-do-key-api",
        ).map { arrayOf<Any>(it) }
    }
}

@Composable
private fun Screen(name: String) {
    when (name) {
        "01-chat" -> PreviewChat()
        "02-tao-anh" -> PreviewImage()
        "03-agent" -> PreviewAgent()
        "04-code-web" -> PreviewCode()
        "05-menu-che-do" -> PreviewModeMenu()
        "06-lich-su" -> PreviewDrawer()
        "07-cai-dat-model" -> PreviewSettingsModel()
        "08-cai-dat-ki-nang" -> PreviewSettingsSkills()
        "09-cai-dat-ket-noi-pc" -> PreviewSettingsPc()
        "10-cai-dat-giao-dien" -> PreviewSettingsLook()
        "11-cai-dat-nhat-ky" -> PreviewSettingsLog()
        "13-che-do-key-api" -> PreviewSettingsKeyMode()
        else -> PreviewSettingsPerm()
    }
}
