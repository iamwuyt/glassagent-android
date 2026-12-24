package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.backdropBlur
import com.glassagent.android.ui.theme.LocalGlass

private val TABS = listOf("Model AI", "Kĩ Năng", "Kết nối PC LAN", "Giao diện", "Nhật ký", "Quyền hệ thống")

/** Trang Báo lỗi, mở thẳng được từ lịch sử phiên. */
const val BUG_PAGE = 8

/** Trung tâm Hướng dẫn, mở từ trang Quyền nên không có nút riêng trên thanh trang. */
const val GUIDE_PAGE = 9

/** Các trang trong mục Quyền hệ thống: số trang (AppState.settingsTab) và tên. */
private val SYSTEM_PAGES = listOf(5 to "Quyền", 7 to "Trợ lý", 6 to "Cập nhật", BUG_PAGE to "Báo lỗi")

@Composable
fun SettingsSheet() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.settingsOpen, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(if (p.liquid || p.light) Color(0x38020617) else Color(0x6B020617)).tap { AppState.settingsOpen = false })
        }
        // Maket: @keyframes slideFromBottom — trượt 18px từ dưới lên, độ mờ 0.4 → 1 trong 150ms ease-out.
        val shift = with(LocalDensity.current) { 18.dp.roundToPx() }
        AnimatedVisibility(
            AppState.settingsOpen,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(150, easing = LinearOutSlowInEasing)) { shift } +
                fadeIn(tween(150, easing = LinearOutSlowInEasing), initialAlpha = 0.4f),
            exit = slideOutVertically(tween(120)) { shift } + fadeOut(tween(120)),
        ) {
            SheetBody()
        }
    }
}

@Composable
private fun SheetBody() {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    // Maket: max-height 82% — bảng co theo nội dung, tối đa 82% chiều cao màn (hợp màn dài 19,5:9 của POCO X8 Pro).
    val maxH = with(LocalDensity.current) { (LocalView.current.rootView.height * 0.82f).toDp() }
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxH)
            .backdropBlur(shape).background(p.sheetFill, shape).border(1.25.dp, p.panelBorder, shape).clip(shape)
            .tap { }
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).width(40.dp).height(4.dp).clip(RoundedCornerShape(50)).background(p.text.copy(alpha = 0.35f)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("Cài đặt hệ thống", modifier = Modifier.weight(1f), size = 14f, weight = FontWeight.Bold, maxLines = 1)
            GBtn("Xong", { AppState.settingsOpen = false }, size = 11f, shape = RoundedCornerShape(50), h = 12.dp, v = 4.dp)
        }
        val cs = RoundedCornerShape(16.dp)
        Column(
            Modifier.fillMaxWidth().background(p.cardFill, cs).border(1.dp, p.cardBorder, cs).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val group = AppState.settingsTab.coerceAtMost(5)
            for (r in 0 until TABS.size / 3) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (c in 0 until 3) {
                        val i = r * 3 + c
                        TabBtn(TABS[i], group == i, Modifier.weight(1f)) { AppState.settingsTab = i }
                    }
                }
            }
        }
        if (AppState.settingsTab >= 5) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((page, name) in SYSTEM_PAGES) TabBtn(name, AppState.settingsTab == page || page == 5 && AppState.settingsTab == GUIDE_PAGE, Modifier.weight(1f)) { AppState.settingsTab = page }
            }
        }
        val scroll = remember(AppState.settingsTab) { ScrollState(0) }
        LaunchedEffect(AppState.settingsScroll) {
            AppState.settingsScroll?.let { scroll.animateScrollTo(it) }
            AppState.settingsScroll = null
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (AppState.settingsTab) {
                0 -> ModelTab()
                1 -> SkillsTab()
                2 -> PcTab()
                3 -> LookTab()
                4 -> LogTab()
                6 -> UpdateTab()
                7 -> AssistTab()
                BUG_PAGE -> BugTab()
                GUIDE_PAGE -> GuideTab()
                else -> PermTab()
            }
        }
    }
}

@Composable
private fun TabBtn(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    if (selected) {
        GBtn(text, onClick, modifier, warm = true, size = 10.5f, shape = shape, h = 6.dp, v = 6.dp)
    } else {
        Box(modifier.clip(shape).tap(onClick).padding(horizontal = 6.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
            GText(text, size = 10.5f, weight = FontWeight.SemiBold, alpha = 0.75f, maxLines = 1)
        }
    }
}
