package com.glassagent.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.ai.QuotaReport
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bug.BugReports
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.backdropBlur
import com.glassagent.android.update.AppUpdater
import com.glassagent.android.update.AppUpdater.Phase

/** Cài đặt: một danh sách, mỗi dòng mở một trang. */
@Composable
fun SettingsSheet() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.settingsOpen, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(if (p.liquid || p.light) Color(0x38020617) else Color(0x6B020617)))
        }
        val shift = with(LocalDensity.current) { 18.dp.roundToPx() }
        AnimatedVisibility(
            AppState.settingsOpen,
            enter = slideInHorizontally(tween(150, easing = LinearOutSlowInEasing)) { -shift } +
                fadeIn(tween(150, easing = LinearOutSlowInEasing), initialAlpha = 0.4f),
            exit = slideOutHorizontally(tween(120)) { -shift } + fadeOut(tween(120)),
        ) {
            Pages()
        }
    }
}

@Composable
private fun Pages() {
    val p = LocalGlass.current
    val page = AppState.settingsPage
    val back = { page.parent.let { if (it == null) AppState.settingsOpen = false else AppState.settingsPage = it } }
    BackHandler(AppState.settingsOpen && page.parent != null && AppState.logRunId == null, onBack = back)
    val scroll = remember(page) { ScrollState(0) }
    LaunchedEffect(AppState.settingsScroll) {
        AppState.settingsScroll?.let { scroll.animateScrollTo(it) }
        AppState.settingsScroll = null
    }
    Column(
        Modifier.fillMaxSize().backdropBlur(RectangleShape).background(p.drawerFill).tap { }
            .statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("Quay lại", back) { chevronLeft(it) }
        }
        GText(page.title, Modifier.padding(start = 18.dp, top = 4.dp, bottom = 10.dp).semantics { heading() }, size = 24f, weight = FontWeight.Bold, maxLines = 1)
        Column(
            Modifier.weight(1f).verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (page == SettingsPage.LIST) 0.dp else 22.dp),
        ) {
            when (page) {
                SettingsPage.LIST -> PageList()
                SettingsPage.MODEL -> ModelTab()
                SettingsPage.KEYS -> KeysTab()
                SettingsPage.QUOTA -> QuotaTab()
                SettingsPage.ROLES -> KeyModeTab()
                SettingsPage.DEVICES -> PcTab()
                SettingsPage.ACCESS -> PermTab()
                SettingsPage.SAFETY -> SafetyTab()
                SettingsPage.ASSIST -> AssistTab()
                SettingsPage.LOOK -> LookTab()
                SettingsPage.SKILLS -> SkillsTab()
                SettingsPage.DAILY -> DailySkillsTab()
                SettingsPage.SCHEDULES -> ScheduleTab()
                SettingsPage.RUN -> RunTab()
                SettingsPage.MCP -> McpTab()
                SettingsPage.HABITS -> HabitsCard()
                SettingsPage.LOG -> LogTab()
                SettingsPage.GUIDE -> GuideTab()
                SettingsPage.BUGS -> BugTab()
                SettingsPage.UPDATE -> UpdateTab()
            }
        }
    }
}

@Composable
private fun PageList() {
    val ctx = LocalContext.current
    AppState.permTick
    AppState.keysTick
    val bugs by BugReports.state.collectAsState()
    val keys = ProviderRouter.providers.sumOf { AppState.keys.keys(it).size }
    val missing = rights(ctx).count { !it.ok }
    PageRow(SettingsPage.MODEL, ProviderRouter.modelLabel(AppState.roleChat.value))
    PageRow(SettingsPage.KEYS, if (keys == 0) "Chưa có" else "$keys")
    AppState.keyHealthTick
    val used = AppKeySource.instance?.let { src -> QuotaReport.of(src, LlmGateway.quota).sumOf { it.used } } ?: 0
    PageRow(SettingsPage.QUOTA, "$used lượt hôm nay")
    Spacer(Modifier.height(20.dp))
    PageRow(
        SettingsPage.DEVICES, if (PcBridge.connected) PcBridge.pcName else if (PcBridge.wanted) "Đang nối lại" else "",
        dot = if (PcBridge.connected) EmeraldC else if (PcBridge.wanted) Color(0xFFF97316) else null,
    )
    PageRow(SettingsPage.ACCESS, if (missing == 0) "" else "Thiếu $missing")
    PageRow(SettingsPage.SAFETY)
    PageRow(SettingsPage.ASSIST)
    Spacer(Modifier.height(20.dp))
    PageRow(SettingsPage.LOOK, GlassMode.entries.firstOrNull { it.key == AppState.glassMode.value }?.label.orEmpty())
    PageRow(SettingsPage.SKILLS, "${AppState.skills.size}")
    PageRow(SettingsPage.HABITS)
    PageRow(SettingsPage.LOG)
    Spacer(Modifier.height(20.dp))
    PageRow(SettingsPage.GUIDE)
    PageRow(SettingsPage.BUGS, if (bugs.waiting.isEmpty()) "" else "${bugs.waiting.size} chờ gửi")
    PageRow(SettingsPage.UPDATE, if (AppUpdater.phase == Phase.Available) "Có bản mới" else "")
}

@Composable
internal fun PageRow(page: SettingsPage, value: String = "", dot: Color? = null) {
    Row(
        Modifier.fillMaxWidth().tap { AppState.settingsPage = page }.padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (dot != null) Dot(dot, 7)
        GText(page.title, size = 15f, maxLines = 1)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (value.isNotEmpty()) GText(value, size = 13.5f, sub = true, maxLines = 1) }
        val c = LocalGlass.current.text.copy(alpha = 0.35f)
        Canvas(Modifier.size(13.dp)) { chevronRight(c) }
    }
}
