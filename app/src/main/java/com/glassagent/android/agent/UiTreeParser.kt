package com.glassagent.android.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.glassagent.android.ai.TokenBudget
import kotlin.math.roundToInt

data class UiNode(
    val text: String,
    val desc: String,
    val resId: String,
    val cls: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val checkable: Boolean = false,
    /** Chữ của các phần tử con, chỉ có khi đây là nút không nhãn (biểu tượng kèm chữ "Gửi" nằm bên trong). */
    val inner: String = "",
    /** Nằm trong một phần tử bấm được: chạm vào chữ này là chạm vào phần tử đó. */
    val inButton: Boolean = false,
    /** Chữ này đã được ghi vào [inner] của nút bọc ngoài. */
    val merged: Boolean = false,
) {
    val label: String get() = if (text.isNotBlank()) text else desc

    /** Nhãn người dùng thấy trên phần tử, kể cả khi chữ nằm ở phần tử con. */
    val title: String get() = label.ifBlank { inner }
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val area: Long get() = (right - left).toLong() * (bottom - top).toLong()
    val interactive: Boolean get() = clickable || editable || scrollable || checkable
}

/** Một nút của cây Trợ năng; tách riêng để kiểm thử được bằng cây giả lập. */
interface UiTree {
    /** Thông tin của nút, null nếu nút không hiện trên màn hình. */
    fun read(): UiNode?
    val childCount: Int
    fun child(i: Int): UiTree?
}

private class AccessibilityTree(private val n: AccessibilityNodeInfo) : UiTree {
    override fun read(): UiNode? {
        if (!n.isVisibleToUser) return null
        val r = Rect()
        n.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return null
        return UiNode(
            n.text?.toString() ?: "", n.contentDescription?.toString() ?: "", n.viewIdResourceName ?: "", n.className?.toString() ?: "",
            r.left, r.top, r.right, r.bottom, n.isClickable, n.isEditable, n.isScrollable, n.isChecked, n.isSelected, n.isCheckable,
        )
    }

    override val childCount: Int get() = n.childCount
    override fun child(i: Int): UiTree? = n.getChild(i)?.let { AccessibilityTree(it) }
}

object UiTreeParser {
    /** Số token tối đa của danh sách phần tử trong một lượt hỏi AI. */
    const val MAX_TOKENS = 2500

    /** Chỉ để không treo máy với trang web hàng nghìn nút hoặc cây lỗi lặp vô tận, không phải mức cắt thông thường. */
    const val MAX_VISITS = 4000

    private const val MAX_TEXT = 200
    private const val MAX_INNER = 40

    fun one(node: AccessibilityNodeInfo): UiNode? = AccessibilityTree(node).read()

    fun flatten(root: AccessibilityNodeInfo?): List<UiNode> = if (root == null) emptyList() else collect(AccessibilityTree(root))

    /**
     * Mọi phần tử tương tác và phần tử có chữ, theo thứ tự trên màn hình, sâu bao nhiêu cũng đọc.
     * Khung bố cục rỗng thì bỏ nhưng vẫn đọc tiếp các phần tử con.
     */
    fun collect(root: UiTree): List<UiNode> {
        class Visit(val tree: UiTree, val button: Int)

        val out = ArrayList<UiNode>()
        val buttonOf = ArrayList<Int>() // vị trí của nút bấm gần nhất bọc ngoài, -1 nếu không có
        val stack = ArrayList<Visit>()
        stack.add(Visit(root, -1))
        var visits = 0
        while (stack.isNotEmpty() && visits < MAX_VISITS) {
            val v = stack.removeAt(stack.size - 1)
            visits++
            // Nút có thể biến mất trong lúc đọc: bỏ nút đó, giữ phần còn lại.
            try {
                var button = v.button
                val n = v.tree.read()
                if (n != null && (n.label.isNotBlank() || n.interactive)) {
                    out.add(n.copy(text = TokenBudget.head(n.text, MAX_TEXT), desc = TokenBudget.head(n.desc, MAX_TEXT), inButton = button >= 0))
                    buttonOf.add(button)
                    if (n.clickable) button = out.size - 1
                }
                for (i in v.tree.childCount - 1 downTo 0) v.tree.child(i)?.let { stack.add(Visit(it, button)) }
            } catch (_: Exception) {
            }
        }
        return nameButtons(out, buttonOf)
    }

    /** Nút không nhãn mà bên trong chỉ có ít chữ thì lấy chữ đó làm nhãn; nhiều chữ (một dòng tin nhắn) thì để riêng. */
    private fun nameButtons(nodes: List<UiNode>, buttonOf: List<Int>): List<UiNode> {
        val kids = nodes.indices.filter { buttonOf[it] >= 0 }.groupBy { buttonOf[it] }
        val out = nodes.toMutableList()
        for ((b, inside) in kids) {
            if (nodes[b].label.isNotBlank() || nodes[b].editable || inside.any { nodes[it].interactive }) continue
            val name = inside.map { nodes[it].label.trim() }.distinct().joinToString(" ")
            if (name.length > MAX_INNER) continue
            out[b] = nodes[b].copy(inner = name)
            inside.forEach { out[it] = nodes[it].copy(merged = true) }
        }
        return out
    }

    /** Màn hình gần như không có gì để đọc (trò chơi, ảnh): cần nhìn ảnh chụp. Khung cuộn trống không tính. */
    fun isBare(nodes: List<UiNode>): Boolean = nodes.count { it.label.isNotBlank() || it.clickable || it.editable } < 3

    fun visibleText(nodes: List<UiNode>): String =
        nodes.map { it.label }.filter { it.isNotBlank() }.joinToString(" | ")

    private fun kind(n: UiNode): String = when {
        n.editable -> "nhập"
        n.checkable -> if (n.checked) "công tắc đang bật" else "công tắc đang tắt"
        n.clickable || n.inButton -> "bấm"
        n.scrollable -> "cuộn"
        else -> "chữ"
    } + if (n.selected) " đang chọn" else ""

    private fun line(i: Int, n: UiNode, w: Int, h: Int, maxLabel: Int): String {
        val full = n.title.replace(Regex("\\s+"), " ").replace('"', '\'').trim()
        val label = if (full.length > maxLabel) TokenBudget.head(full, maxLabel) + "…" else full
        // Mã phần tử chỉ giúp ích khi không có nhãn, hoặc để biết ô nhập nào là ô nào.
        val id = if (label.isEmpty() || n.editable) n.resId.substringAfterLast("/").take(40) else ""
        val sb = StringBuilder("[").append(i).append("] ").append(kind(n))
        if (label.isNotEmpty()) sb.append(" \"").append(label).append('"')
        if (id.isNotEmpty()) sb.append(" id=").append(id)
        return sb.append(" @").append(percent(n.cx, w)).append(',').append(percent(n.cy, h)).toString()
    }

    private fun percent(v: Int, size: Int): Int = if (size > 0) (v * 100.0 / size).roundToInt().coerceIn(0, 100) else 0

    /**
     * Danh sách phần tử gửi cho AI, không quá [limit] token. Số trong ngoặc vuông là vị trí trong [nodes].
     * Không đủ chỗ thì rút ngắn nhãn trước, rồi giữ theo thứ tự: ô nhập, nút có nhãn, chữ, phần còn lại.
     */
    fun toPrompt(nodes: List<UiNode>, w: Int, h: Int, limit: Int = MAX_TOKENS): String {
        val shown = nodes.indices.filter { !nodes[it].merged && !isBareWrapper(nodes, it) }
        var lines = emptyMap<Int, String>()
        for (maxLabel in listOf(MAX_TEXT, 100, 60)) {
            lines = shown.associateWith { line(it, nodes[it], w, h, maxLabel) }
            if (total(lines.values) <= limit) return lines.values.joinToString("\n")
        }
        var room = limit - 30
        val kept = HashSet<Int>()
        fun take(which: List<Int>, share: Int) {
            var left = minOf(share, room)
            for (i in which) {
                val cost = TokenBudget.estimate(lines.getValue(i)) + 1
                if (i in kept || cost > left) continue
                left -= cost
                room -= cost
                kept.add(i)
            }
        }
        val fields = shown.filter { nodes[it].editable }
        val named = shown.filter { nodes[it].interactive && nodes[it].title.isNotBlank() }
        val texts = shown.filter { !nodes[it].interactive }
        take(fields, room)
        // Màn hình toàn nút vẫn chừa một phần ba cho chữ, để AI đọc được tin nhắn, giá tiền.
        take(named, maxOf(room * 2 / 3, room - texts.sumOf { TokenBudget.estimate(lines.getValue(it)) + 1 }))
        take(texts, room)
        take(shown, room)
        return (shown.filter { it in kept }.map { lines.getValue(it) } + "(còn ${shown.size - kept.size} phần tử ít quan trọng chưa ghi, cuộn để xem thêm)").joinToString("\n")
    }

    private fun total(lines: Collection<String>): Int = lines.sumOf { TokenBudget.estimate(it) + 1 }

    /** Khung bấm được nhưng không nhãn, không mã, mà chữ bên trong đã ghi riêng từng dòng: chạm vào chữ là đủ. */
    private fun isBareWrapper(nodes: List<UiNode>, i: Int): Boolean {
        val n = nodes[i]
        if (n.title.isNotBlank() || n.editable || n.checkable || n.scrollable) return false
        val next = nodes.getOrNull(i + 1) ?: return false
        return next.inButton && next.label.isNotBlank() && next.left >= n.left && next.right <= n.right && next.top >= n.top && next.bottom <= n.bottom
    }

    /** Nút nhỏ nhất chứa điểm chạm (ưu tiên nút có thể bấm). */
    fun nodeAt(nodes: List<UiNode>, x: Int, y: Int): UiNode? {
        val hits = nodes.filter { x in it.left..it.right && y in it.top..it.bottom }
        return hits.filter { it.clickable || it.label.isNotBlank() }.minByOrNull { it.area }
    }
}
