package com.glassagent.android.preview

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.glassagent.android.R
import androidx.compose.runtime.Composable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ui.lumi.CalmScreen
import com.glassagent.android.ui.lumi.CalmView
import com.glassagent.android.ui.preview.PreviewAgent
import com.glassagent.android.ui.preview.PreviewAssistListening
import com.glassagent.android.ui.preview.PreviewAttach
import com.glassagent.android.ui.preview.PreviewApart
import com.glassagent.android.ui.preview.PreviewBugReport
import com.glassagent.android.ui.preview.PreviewLocalAsk
import com.glassagent.android.ui.preview.PreviewMcp
import com.glassagent.android.ui.preview.PreviewSkillOffer
import com.glassagent.android.ui.preview.PreviewLumiAsk
import com.glassagent.android.ui.preview.PreviewAssistProblem
import com.glassagent.android.ui.preview.PreviewChat
import com.glassagent.android.ui.preview.PreviewChatDark
import com.glassagent.android.ui.preview.PreviewChatLiquid
import com.glassagent.android.ui.preview.PreviewCode
import com.glassagent.android.ui.preview.PreviewDrawer
import com.glassagent.android.ui.preview.PreviewHome
import com.glassagent.android.ui.preview.PreviewHomeDark
import com.glassagent.android.ui.preview.PreviewHomeLiquid
import com.glassagent.android.ui.preview.PreviewImage
import com.glassagent.android.ui.preview.PreviewIntro
import com.glassagent.android.ui.preview.PreviewModeMenu
import com.glassagent.android.ui.preview.PreviewFaces
import com.glassagent.android.ui.preview.PreviewHalted
import com.glassagent.android.ui.preview.PreviewLanMeet
import com.glassagent.android.ui.preview.PreviewRefraction
import com.glassagent.android.ui.preview.PreviewPin
import com.glassagent.android.ui.preview.PreviewPcTab
import com.glassagent.android.ui.preview.PreviewProblem
import com.glassagent.android.ui.preview.PreviewRunLog
import com.glassagent.android.ui.preview.PreviewSessions
import com.glassagent.android.ui.preview.PreviewSettingsAssist
import com.glassagent.android.ui.preview.PreviewSettingsKeyMode
import com.glassagent.android.ui.preview.PreviewSettingsLog
import com.glassagent.android.ui.preview.PreviewSettingsLook
import com.glassagent.android.ui.preview.PreviewSettingsModel
import com.glassagent.android.ui.preview.PreviewSettingsPc
import com.glassagent.android.ui.preview.PreviewSettingsPerm
import com.glassagent.android.ui.preview.PreviewSettingsSkills
import com.glassagent.android.ui.preview.PreviewGuide
import com.glassagent.android.ui.preview.PreviewHabits
import com.glassagent.android.ui.preview.PreviewTour
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Mode
import com.glassagent.android.ui.preview.GlassPreviewScreen
import com.glassagent.android.ui.preview.PreviewHomeFirst
import com.glassagent.android.ui.preview.PreviewLinked
import com.glassagent.android.ui.preview.PreviewPlus
import com.glassagent.android.ui.preview.PreviewMiniBar
import com.glassagent.android.ui.preview.PreviewSettingsUpdate
import com.glassagent.android.ui.preview.PreviewSplash
import com.glassagent.android.ui.preview.PreviewWidgets
import com.glassagent.android.ui.theme.Lens
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.ui.preview.PreviewSettingsList
import com.glassagent.android.ui.preview.PreviewQuota
import com.glassagent.android.ui.preview.PreviewSettingsPage
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    /** Tab Chế độ Key API, Kết nối PC và Giao diện dài hơn 1 màn hình: dùng màn hình cao để ảnh chụp thấy đủ. */
    @get:Rule(order = 0)
    val tallScreen = object : ExternalResource() {
        override fun before() {
            if (name.take(2) in setOf("09", "10", "13", "67", "68")) RuntimeEnvironment.setQualifiers("+h2200dp")
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun capture() {
        // App có hiệu ứng chạy mãi (gợn sóng, vòng sáng...): dừng đồng hồ của Compose rồi tự cho chạy 1,5 giây,
        // nếu không bài test sẽ chờ giao diện "đứng yên" mãi mãi.
        // Robolectric mặc định không có bộ nhớ ngoài, khiến Environment.isExternalStorageManager() (tab Quyền) bị lỗi.
        ShadowEnvironment.addExternalDir("sdcard")
        Lens.enabled = false
        compose.mainClock.autoAdvance = false
        compose.setContent { Screen(name) }
        if (name == "69-goi-y") {
            compose.mainClock.advanceTimeBy(500)
            compose.onNode(hasSetTextAction()).requestFocus()
        }
        compose.mainClock.advanceTimeBy(if (name.drop(3).startsWith("mo-dau")) 4_900 else 1_500)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any>> = listOf(
            "01-chat", "02-tao-anh", "03-agent", "04-code-web", "05-menu-che-do", "06-lich-su",
            "07-cai-dat-model", "08-cai-dat-ki-nang", "09-cai-dat-ket-noi-pc", "10-cai-dat-giao-dien",
            "11-cai-dat-nhat-ky", "12-cai-dat-quyen", "13-che-do-key-api",
            "14-cai-dat-tro-ly", "15-tro-ly-dang-nghe", "16-tro-ly-thieu-quyen",
            "17-man-hinh-chinh", "18-chinh-kinh-long", "19-chinh-toi", "20-chat-toi", "21-chat-kinh-long",
            "22-mo-dau-minimal", "23-mo-dau-dynamic", "24-mo-dau-cute", "25-mo-dau-cinematic", "26-mo-dau-interactive",
            "27-huong-dan-1", "28-huong-dan-3", "29-huong-dan-5", "30-huong-dan-8-toi",
            "31-het-luot-ai", "32-mat-quyen-tro-nang", "33-nhieu-phien", "34-nhat-ky-agent", "35-mat-mang-toi", "36-sai-key-kinh-long", "37-ghep-bang-pin",
            "38-mini-bar", "39-mini-bar-toi", "40-mini-bar-kinh-long", "41-widget", "42-widget-kinh-long", "43-widget-toi", "44-man-chao-1", "45-man-chao-2", "46-man-chao-toi", "47-cai-dat-cap-nhat",
            "48-kinh-khuc-xa", "49-hai-lumi", "50-ba-lumi-toi", "51-net-mat", "52-net-mat-toi",
            "53-dinh-kem-tep", "54-bao-loi", "55-bao-loi-toi", "56-hoi-phep-tai-may", "57-tho-478", "58-tap-theo-hiep-toi", "59-dong-ho", "60-ket-noi-ba-may", "61-lech-dai-mang", "62-icon", "63-lumi-hoi-lai", "64-lumi-hoi-lai-toi", "65-thoi-quen", "66-thoi-quen-toi", "67-huong-dan-chi-tiet", "68-huong-dan-chi-tiet-kinh-long",
            "69-goi-y", "70-lan-mo-dau", "71-nut-cong-chat", "72-nut-cong-agent", "73-nut-cong-tao-anh", "74-dang-noi-pc", "75-code-web-trong", "76-cai-dat", "77-cai-dat-toi", "78-cai-dat-kinh-long", "79-api-key", "80-an-toan", "81-lich-chay", "82-cach-chay", "83-quy-trinh-co-san", "84-mcp", "85-luu-ki-nang", "86-huong-dan", "87-han-muc",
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
        "14-cai-dat-tro-ly" -> PreviewSettingsAssist()
        "15-tro-ly-dang-nghe" -> PreviewAssistListening()
        "16-tro-ly-thieu-quyen" -> PreviewAssistProblem()
        "17-man-hinh-chinh" -> PreviewHome()
        "69-goi-y" -> PreviewHome()
        "70-lan-mo-dau" -> PreviewHomeFirst()
        "71-nut-cong-chat" -> PreviewPlus(Mode.CHAT)
        "72-nut-cong-agent" -> PreviewPlus(Mode.AGENT)
        "73-nut-cong-tao-anh" -> PreviewPlus(Mode.IMAGE)
        "74-dang-noi-pc" -> PreviewLinked()
        "75-code-web-trong" -> GlassPreviewScreen(Mode.CODE, home = true)
        "76-cai-dat" -> PreviewSettingsList()
        "77-cai-dat-toi" -> PreviewSettingsList("dark" to "black")
        "78-cai-dat-kinh-long" -> PreviewSettingsList("liquid" to "sunset")
        "79-api-key" -> PreviewSettingsPage(SettingsPage.KEYS)
        "80-an-toan" -> PreviewSettingsPage(SettingsPage.SAFETY)
        "81-lich-chay" -> PreviewSettingsPage(SettingsPage.SCHEDULES)
        "82-cach-chay" -> PreviewSettingsPage(SettingsPage.RUN)
        "83-quy-trinh-co-san" -> PreviewSettingsPage(SettingsPage.DAILY)
        "84-mcp" -> PreviewMcp()
        "85-luu-ki-nang" -> PreviewSkillOffer()
        "86-huong-dan" -> PreviewSettingsPage(SettingsPage.GUIDE)
        "87-han-muc" -> PreviewQuota()
        "54-bao-loi" -> PreviewBugReport(false)
        "55-bao-loi-toi" -> PreviewBugReport(true)
        "56-hoi-phep-tai-may" -> PreviewLocalAsk()
        "63-lumi-hoi-lai" -> PreviewLumiAsk("light")
        "64-lumi-hoi-lai-toi" -> PreviewLumiAsk("dark")
        "65-thoi-quen" -> PreviewHabits("light" to "white")
        "66-thoi-quen-toi" -> PreviewHabits("dark" to "black")
        "67-huong-dan-chi-tiet" -> PreviewGuide("light" to "white")
        "68-huong-dan-chi-tiet-kinh-long" -> PreviewGuide("liquid" to "sunset")
        "57-tho-478" -> CalmScreen(CalmView.Breathe, true, 2.6) { }
        "58-tap-theo-hiep-toi" -> CalmScreen(CalmView.Workout(40, 20, 6), false, 82.0) { }
        "59-dong-ho" -> CalmScreen(CalmView.Clock, true) { }
        "60-ket-noi-ba-may" -> PreviewPcTab()
        "61-lech-dai-mang" -> PreviewApart()
        "18-chinh-kinh-long" -> PreviewHomeLiquid()
        "19-chinh-toi" -> PreviewHomeDark()
        "20-chat-toi" -> PreviewChatDark()
        "21-chat-kinh-long" -> PreviewChatLiquid()
        "22-mo-dau-minimal", "23-mo-dau-dynamic", "24-mo-dau-cute", "25-mo-dau-cinematic", "26-mo-dau-interactive" ->
            PreviewIntro(name.substringAfterLast('-'))
        "27-huong-dan-1" -> PreviewTour(0)
        "28-huong-dan-3" -> PreviewTour(2)
        "29-huong-dan-5" -> PreviewTour(4)
        "30-huong-dan-8-toi" -> PreviewTour(7, "dark" to "black")
        "31-het-luot-ai" -> PreviewProblem(AiProblem.Kind.QUOTA)
        "32-mat-quyen-tro-nang" -> PreviewHalted()
        "33-nhieu-phien" -> PreviewSessions()
        "34-nhat-ky-agent" -> PreviewRunLog()
        "35-mat-mang-toi" -> PreviewProblem(AiProblem.Kind.NETWORK, "dark" to "black")
        "36-sai-key-kinh-long" -> PreviewProblem(AiProblem.Kind.AUTH, "liquid" to "sunset")
        "37-ghep-bang-pin" -> PreviewPin()
        "38-mini-bar" -> PreviewMiniBar(GlassMode.LIGHT, true)
        "39-mini-bar-toi" -> PreviewMiniBar(GlassMode.DARK, false)
        "40-mini-bar-kinh-long" -> PreviewMiniBar(GlassMode.LIQUID, false)
        "41-widget" -> PreviewWidgets("light")
        "42-widget-kinh-long" -> PreviewWidgets("liquid")
        "43-widget-toi" -> PreviewWidgets("dark")
        "44-man-chao-1" -> PreviewSplash(260f, true)
        "45-man-chao-2" -> PreviewSplash(640f, true)
        "46-man-chao-toi" -> PreviewSplash(640f, false)
        "47-cai-dat-cap-nhat" -> PreviewSettingsUpdate()
        "48-kinh-khuc-xa" -> PreviewRefraction()
        "49-hai-lumi" -> PreviewLanMeet(listOf("MAY-TINH-NHA"), 3.4, true)
        "50-ba-lumi-toi" -> PreviewLanMeet(listOf("MAY-TINH-NHA", "iPhone 17"), 2.0, false)
        "51-net-mat" -> PreviewFaces(true)
        "52-net-mat-toi" -> PreviewFaces(false)
        "53-dinh-kem-tep" -> PreviewAttach()
        "62-icon" -> PreviewIcon()
        else -> PreviewSettingsPerm()
    }
}

/** Icon trên màn hình chính, theo kiểu cắt tròn và kiểu ô bo góc của các hãng. */
@Composable
private fun PreviewIcon() {
    val icon = LocalContext.current.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
    Row(Modifier.background(Color.White).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        for (shape in listOf(CircleShape, RoundedCornerShape(28))) {
            Canvas(Modifier.size(144.dp).clip(shape)) {
                val out = (size.width / 4).toInt() // lớp vẽ rộng 108, chỉ 72 ở giữa hiện ra
                for (layer in listOf(icon.background, icon.foreground)) {
                    layer.setBounds(-out, -out, size.width.toInt() + out, size.height.toInt() + out)
                    layer.draw(drawContext.canvas.nativeCanvas)
                }
            }
        }
    }
}
