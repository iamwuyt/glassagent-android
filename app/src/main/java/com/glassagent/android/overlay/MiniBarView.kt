package com.glassagent.android.overlay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.glassagent.android.R
import com.glassagent.android.agent.RunUi
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.data.GlassMode
import com.glassagent.android.ui.lumi.LumiMood

/**
 * Hình dạng của Mini-Bar: thanh 312dp có Lumi, tên việc, sóng và nút; thu lại thì chỉ còn vòng Lumi với con số bên dưới.
 * Chỉ vẽ và báo lại cú bấm, mọi việc với cửa sổ nổi nằm ở [MiniBarService].
 */
class MiniBarView(ctx: Context, private val on: Actions) : LinearLayout(ctx) {
    interface Actions {
        fun read()
        fun togglePause()
        fun nextGlass()
        fun stop()
        fun allow()
        fun always()
        fun deny()

        /** Ô chat vừa mở hoặc đóng: cửa sổ cần nhận bàn phím khi mở và trả lại khi đóng. */
        fun chat(open: Boolean)
        fun send(text: String)
    }

    val orb = LumiOrbView(ctx)
    private val side = column()
    private val dot = View(ctx)
    private val status = label(13.5f, bold = true)
    private val time = label(12.5f, bold = true)
    private val desc = label(12.5f)
    private val note = label(12.5f)
    private val wave = HarmonicWaveView(ctx)
    private val read = label(10.5f, bold = true)
    private val pause = icon(R.drawable.ic_bar_pause, "Tạm dừng") { on.togglePause() }
    private val chat = icon(R.drawable.ic_bar_chat, "Nhắn thêm cho Lumi") { openChat(!chatting) }
    private val glass = icon(R.drawable.ic_bar_glass, "Đổi màu kính") { on.nextGlass() }
    private val stop = icon(R.drawable.ic_bar_stop, "Dừng") { on.stop() }
    private val ask = column()
    private val askText = label(13.5f, bold = true)
    private val allow = answer { on.allow() }
    private val always = answer { on.always() }
    private val deny = answer { on.deny() }
    private val write = LinearLayout(ctx)
    private val field = Field(ctx)
    val send = LumiOrbView(ctx).apply {
        arrow = true
        contentDescription = "Gửi, giữ để nói"
        setOnClickListener { submit() }
    }
    private var asking = false
    private var last: RunUi? = null
    private var canRead = false
    private var lastPulse = -1
    private var light = true
    private var mode = GlassMode.LIGHT
    private var blurred = false

    /** Ô chat đang mở. Đóng mà chưa gửi thì chữ đang viết vẫn còn. */
    var chatting = false
        private set

    var bubble = false
        set(v) {
            if (field == v) return
            if (v) openChat(false)
            field = v
            layoutParts()
            paint()
            morph()
        }

    init {
        orientation = VERTICAL
        val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(orb)
        top.addView(side, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })

        val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(dot, LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(6) })
        head.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(time, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        time.fontFeatureSettings = "tnum"

        val foot = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        foot.addView(wave, LayoutParams(0, dp(18), 1f))
        read.text = "Đọc"
        read.contentDescription = "Đọc nội dung màn hình"
        read.gravity = Gravity.CENTER
        read.setPadding(dp(10), 0, dp(10), 0)
        read.setOnClickListener { on.read() }
        foot.addView(read, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26)).apply { leftMargin = dp(6) })
        for (b in listOf(chat, pause, glass, stop)) foot.addView(b, LayoutParams(dp(26), dp(26)).apply { leftMargin = dp(5) })

        side.addView(head)
        side.addView(desc)
        side.addView(note)
        note.maxLines = 2
        pin("")
        side.addView(foot, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
        addView(top)

        ask.setPadding(dp(4), 0, dp(2), 0)
        ask.visibility = GONE
        askText.maxLines = 10 // câu xin phép phải đọc được trọn vẹn
        askText.setPadding(0, 0, 0, dp(8))
        ask.addView(askText)
        val row = LinearLayout(ctx)
        for ((i, b) in listOf(allow, always, deny).withIndex()) {
            row.addView(b, LayoutParams(0, dp(34), 1f).apply { if (i > 0) leftMargin = dp(6) })
        }
        ask.addView(row)
        addView(ask, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Một viên thuốc viền mảnh, mũi tên giữa vòng Lumi nằm bên trong, như thanh nhập của app.
        write.gravity = Gravity.CENTER_VERTICAL
        write.setPadding(0, dp(1), dp(4), dp(1))
        write.addView(field, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        write.addView(send, LayoutParams(dp(44), dp(44)))
        addView(write, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        layoutParts()
    }

    fun openChat(open: Boolean) {
        if (chatting == open) return
        chatting = open
        layoutParts()
        if (!open) field.letGo()
        on.chat(open)
        if (open) field.requestFocus()
        last?.let { bind(it, canRead) }
    }

    /** Chữ vừa nghe được, hiện dần trong ô chat; [done] thì gửi luôn. */
    fun hear(text: String, done: Boolean) {
        field.setText(text)
        field.setSelection(field.length())
        if (done) submit()
    }

    /** Đang nghe, hoặc vì sao chưa nghe được: nói ngay trong ô chat. */
    fun listening(on: Boolean, locked: Boolean, problem: String) {
        send.mood = if (on) LumiMood.VOICE else LumiMood.HAPPY
        field.hint = when {
            on && locked -> "Đang nghe, chạm ↑ để gửi"
            on -> "Đang nghe, thả tay để gửi"
            else -> problem.ifEmpty { HINT }
        }
    }

    private fun submit() {
        val text = field.text.toString().trim()
        if (text.isEmpty()) return
        field.text.clear()
        on.send(text)
        openChat(false)
    }

    fun bind(s: RunUi, canRead: Boolean) {
        val step = s.approvalKind == "step"
        val waiting = s.approvalText != null
        last = s
        this.canRead = canRead
        // Đóng ô chat sẽ vẽ lại cả thanh theo trạng thái mới.
        if (chatting && (waiting || s.recording)) return openChat(false)
        val question = !s.running && !s.recording && s.end == RunEnd.QUESTION
        orb.mood = LumiOrbView.moodOf(s)
        val number = LumiOrbView.numberOf(s)
        orb.number = if (bubble) number else ""
        numberText = number
        time.text = number
        status.text = when {
            waiting && step -> "Chạy thử, chờ bấm Tiếp"
            waiting -> "Cần xác nhận"
            s.recording -> "Đang ghi thao tác"
            s.running && chatting -> "Lumi chờ bạn nhắn"
            s.paused -> "Đang tạm dừng"
            s.running && s.totalRounds == 0 && s.infinite -> "Lumi đang xử lý, vòng ${s.rounds + 1}"
            s.running -> "Lumi đang xử lý"
            s.talk.isNotEmpty() -> s.talk
            s.end == RunEnd.LOCKED -> "Tầng Đỏ đã khóa"
            s.end == RunEnd.HALTED -> "Smart Stop đã dừng"
            question -> "Lumi hỏi bạn"
            else -> "Đã kết thúc"
        }
        dot.background = round(
            when {
                waiting || s.recording || question -> 0xFFF59E0B.toInt()
                s.paused || s.running && chatting -> 0xFF94A3B8.toInt()
                else -> 0xFF10B981.toInt()
            },
            99,
        )
        desc.maxLines = if (question || s.talk.isNotEmpty()) 4 else 1 // câu hỏi và câu trả lời phải đọc được trọn vẹn
        desc.show(if (waiting) "" else s.desc.ifBlank { s.title })
        pause.setImageResource(if (s.paused) R.drawable.ic_bar_play else R.drawable.ic_bar_pause)
        pause.contentDescription = if (s.paused) "Tiếp tục" else "Tạm dừng"
        pause.visibility = if (s.running && !waiting) VISIBLE else GONE
        val busy = s.running || s.recording
        stop.setImageResource(if (busy) R.drawable.ic_bar_stop else R.drawable.ic_bar_close)
        stop.contentDescription = if (busy) "Dừng" else "Cất Mini-Bar"
        read.visibility = if (canRead && !s.recording && !waiting && !chatting) VISIBLE else GONE
        chat.visibility = if (waiting || s.recording) GONE else VISIBLE
        glass.visibility = if (waiting || chatting) GONE else VISIBLE
        orb.resting = !busy && !s.fresh
        wave.visibility = if (waiting || orb.resting) INVISIBLE else VISIBLE
        if (s.pulse != lastPulse) {
            lastPulse = s.pulse
            wave.pulse()
        }
        allow.text = if (step) "Tiếp" else "Cho phép"
        always.text = if (step) "Chạy hết" else "Luôn phép"
        deny.text = if (step) "Dừng" else "Từ chối"
        if (waiting) askText.text = s.approvalText
        val opening = waiting && !asking
        asking = waiting
        ask.visibility = if (asking && !bubble) VISIBLE else GONE
        if (opening) {
            ask.pivotY = 0f
            ask.scaleY = 0f
            ask.alpha = 0f
            ask.animate().scaleY(1f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private var numberText = ""

    /** Dòng ghi chú người dùng ghim lại, rỗng thì ẩn. */
    fun pin(words: String) {
        note.text = words
        note.visibility = if (words.isEmpty()) GONE else VISIBLE
    }

    /** [light] là chữ tối trên nền sáng; kính lỏng đổi theo màn hình bên dưới. [blurred]: app phía sau đang được làm mờ. */
    fun theme(mode: GlassMode, light: Boolean, blurred: Boolean = false) {
        this.blurred = blurred
        this.mode = mode
        this.light = light
        paint()
    }

    private fun layoutParts() {
        side.visibility = if (bubble) GONE else VISIBLE
        ask.visibility = if (asking && !bubble) VISIBLE else GONE
        write.visibility = if (chatting && !bubble) VISIBLE else GONE
        orb.number = if (bubble) numberText else ""
        orb.backed = bubble
        orb.contentDescription = if (bubble) "Mở Mini-Bar" else "Thu nhỏ còn Lumi"
        orb.layoutParams = LayoutParams(dp(if (bubble) BUBBLE_DP else 56), dp(if (bubble) BUBBLE_DP + 10 else 56))
    }

    private fun paint() {
        val main = if (light) 0xFF0B0F19.toInt() else 0xFFF8FAFC.toInt()
        val sub = if (light) 0xFF475569.toInt() else 0xFFCBD5E1.toInt()
        val soft = if (light) 0x140F172A else 0x24FFFFFF
        orb.light = light
        if (bubble) {
            background = null
            setPadding(0, 0, 0, 0)
        } else {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, fills()).apply {
                cornerRadius = dp(CORNER_DP).toFloat()
                setStroke(dp(1), if (light) 0x290F172A else 0x3DFFFFFF)
            }
            setPadding(dp(10), dp(9), dp(12), dp(9))
        }
        for (t in listOf(status, time, askText)) t.setTextColor(main)
        desc.setTextColor(sub)
        note.setTextColor(if (light) 0xFFC2410C.toInt() else 0xFFFDBA74.toInt())
        read.setTextColor(main)
        read.background = round(soft, 13)
        for (b in listOf(chat, pause, glass, stop)) {
            b.background = round(soft, 13)
            b.imageTintList = ColorStateList.valueOf(main)
        }
        field.setTextColor(main)
        field.setHintTextColor(sub)
        write.background = round(if (mode == GlassMode.LIQUID) soft else if (light) Color.WHITE else 0xF219191B.toInt(), 23, if (light) 0x290F172A else 0x3DFFFFFF)
        send.light = light
        allow.setTextColor(Color.WHITE)
        allow.background = round(0xFFD4470C.toInt(), 99)
        always.setTextColor(sub)
        deny.setTextColor(sub)
    }

    /** Máy không làm mờ được app phía sau thì kính lỏng phải đục hơn để chữ vẫn đọc được. */
    private fun fills(): IntArray = when {
        mode == GlassMode.LIQUID && blurred && light -> intArrayOf(0xA6FFFFFF.toInt(), 0x85F1F5F9.toInt(), 0x9EFFFFFF.toInt())
        mode == GlassMode.LIQUID && blurred -> intArrayOf(0x8F273146.toInt(), 0x7A141A29, 0x8F372420.toInt())
        mode == GlassMode.LIQUID && light -> intArrayOf(0xEBFFFFFF.toInt(), 0xD1F1F5F9.toInt(), 0xE6FFFFFF.toInt())
        mode == GlassMode.LIQUID -> intArrayOf(0xD9273146.toInt(), 0xCC141A29.toInt(), 0xD9372420.toInt())
        light -> intArrayOf(0xFAFFFFFF.toInt(), 0xFAFFFFFF.toInt())
        else -> intArrayOf(0xF50B0F19.toInt(), 0xF50B0F19.toInt())
    }

    private fun morph() {
        animate().cancel()
        scaleX = 0.88f
        scaleY = 0.88f
        animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    /** Ô nhập của phần chat: tự gọi bàn phím khi cửa sổ nổi được nhận phím, bấm Quay lại thì đóng. */
    private inner class Field(ctx: Context) : EditText(ctx) {
        private val keys = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

        init {
            hint = HINT
            textSize = 13f
            typeface = resources.getFont(R.font.inter_regular)
            background = null
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(6), dp(8))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            // Câu dài xuống dòng nhưng phím Enter vẫn là Gửi.
            setHorizontallyScrolling(false)
            maxLines = 3
            setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_SEND).also { if (it) submit() } }
        }

        fun letGo() {
            keys.hideSoftInputFromWindow(windowToken, 0)
            clearFocus()
        }

        override fun onWindowFocusChanged(has: Boolean) {
            super.onWindowFocusChanged(has)
            if (has && chatting) post {
                requestFocus()
                keys.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        override fun onKeyPreIme(code: Int, e: KeyEvent): Boolean {
            if (code != KeyEvent.KEYCODE_BACK || !chatting) return super.onKeyPreIme(code, e)
            if (e.action == KeyEvent.ACTION_UP) openChat(false)
            return true
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }

    private fun label(size: Float, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setPadding(0, dp(1), 0, dp(1))
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun icon(res: Int, name: String, tap: () -> Unit) = ImageView(context).apply {
        setImageResource(res)
        contentDescription = name
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setOnClickListener { tap() }
    }

    private fun answer(tap: () -> Unit) = label(13f, bold = true).apply {
        gravity = Gravity.CENTER
        setOnClickListener { tap() }
    }

    private fun TextView.show(value: String) {
        if (value != text.toString()) text = value
        visibility = if (value.isBlank()) GONE else VISIBLE
    }

    private fun round(fill: Int, radius: Int, edge: Int = 0) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
        if (edge != 0) setStroke(dp(1), edge)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val WIDTH_DP = 312
        const val BUBBLE_DP = 62
        const val CORNER_DP = 24
        private const val HINT = "Nhắn thêm cho Lumi"

        /** Độ mờ của app phía sau khi dùng kính lỏng, theo tài liệu thiết kế. */
        const val BLUR_PX = 48
    }
}
