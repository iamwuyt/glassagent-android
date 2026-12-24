package com.glassagent.android

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Msg
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillStep
import com.glassagent.android.ui.lumi.Welcome
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment

/** Mở app thật (MainActivity) như người mới cài: đoạn mở đầu, hướng dẫn 8 bước, rồi từng trang. App sập ở đâu thì bài này đỏ ở đó. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp-440dpi")
class OpenAppTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun setUp() {
        ShadowEnvironment.addExternalDir("sdcard")
        rule.mainClock.autoAdvance = false
        // Robolectric không có thanh trạng thái, máy thật thì có, nên phải tự thêm mới giống máy thật.
        rule.runOnUiThread {
            val bars = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 110, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 66)).build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, bars)
            Welcome.replayIntro(rule.activity)
        }
        run()
    }

    @After fun tearDown() = AppState.tourDone.set(false)

    private fun run(ms: Long = 800) = rule.mainClock.advanceTimeBy(ms)
    private fun press(text: String) { rule.onNodeWithText(text).performClick(); run() }

    @Test fun skipIntroThenWholeTour() {
        press("Bỏ qua")
        rule.onNodeWithText("1. Chọn không gian làm việc").assertExists()
        val last = Welcome.steps(rule.activity).lastIndex
        repeat(last) { press("Tiếp theo") }
        repeat(last) { press("Quay lại") }
        repeat(last) { press("Tiếp theo") }
        press("Hoàn tất")
        assertFalse(Welcome.touring)
        assertTrue(AppState.tourDone.value)
    }

    @Test fun introEndsByItself() {
        run(20_000)
        assertTrue(Welcome.touring)
        press("Bỏ qua")
        assertFalse(Welcome.touring)
    }

    @Test fun everyPageOpens() {
        press("Bỏ qua")
        press("Bỏ qua")
        for (m in Mode.entries) { rule.runOnUiThread { AppState.mode = m }; run() }
        rule.runOnUiThread { AppState.drawerOpen = true }; run()
        rule.runOnUiThread { AppState.drawerOpen = false }; run()
        // Kĩ Năng tự học: thẻ đề nghị lưu ở khung trò chuyện, rồi dòng mở ra ở trang Kĩ Năng.
        val learned = Skill("sk_thu", "Tìm tai nghe trên Shopee", steps = listOf(SkillStep(1, "home"), SkillStep(2, "tap", targetText = "Tìm")), phrase = "Tìm {{từ khóa}} trên Shopee", params = listOf("từ khóa" to "tai nghe"), tokens = 900)
        rule.runOnUiThread { AppState.mode = Mode.AGENT; AppState.addMsg(Msg("user", "nhờ việc"), AppState.currentSessionId, "agent"); AppState.skillOffers[AppState.currentSessionId] = learned }; run()
        rule.onNodeWithText("Lưu 2 bước này thành Kĩ Năng?").assertExists()
        press("Lưu")
        rule.runOnUiThread { AppState.openSettings(SettingsPage.SKILLS) }; run()
        rule.onNodeWithText(learned.name).performScrollTo()
        press(learned.name)
        rule.onNodeWithText("2 bước, 0 lần, đỡ tốn 0 token").assertExists()
        rule.onNodeWithText(learned.phrase).assertExists()
        rule.runOnUiThread { AppState.removeSkill(learned.id) }; run()
        for (p in SettingsPage.entries) { rule.runOnUiThread { AppState.openSettings(p) }; run() }
        rule.runOnUiThread { AppState.settingsOpen = false; AppState.plusMenuOpen = true }; run()
    }

    @Test fun oneHandTour() {
        AppState.oneHand.set(true)
        press("Bỏ qua")
        repeat(Welcome.steps(rule.activity).lastIndex) { press("Tiếp theo") }
        AppState.oneHand.set(false)
    }
}
