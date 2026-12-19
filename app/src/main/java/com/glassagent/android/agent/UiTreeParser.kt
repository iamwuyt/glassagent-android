package com.glassagent.android.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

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
) {
    val label: String get() = if (text.isNotBlank()) text else desc
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val area: Long get() = (right - left).toLong() * (bottom - top).toLong()
}

object UiTreeParser {
    fun flatten(root: AccessibilityNodeInfo?, max: Int = 160): List<UiNode> {
        val out = ArrayList<UiNode>()
        if (root == null) return out
        walk(root, out, max, 0)
        return out
    }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<UiNode>, max: Int, depth: Int) {
        if (out.size >= max || depth > 40) return
        try {
            if (n.isVisibleToUser) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val text = n.text?.toString() ?: ""
                val desc = n.contentDescription?.toString() ?: ""
                val useful = text.isNotBlank() || desc.isNotBlank() || n.isClickable || n.isEditable
                if (useful && r.width() > 0 && r.height() > 0) {
                    out.add(
                        UiNode(
                            text.take(80), desc.take(80), n.viewIdResourceName ?: "", n.className?.toString() ?: "",
                            r.left, r.top, r.right, r.bottom, n.isClickable, n.isEditable, n.isScrollable,
                            n.isChecked, n.isSelected,
                        )
                    )
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, out, max, depth + 1)
            }
        } catch (_: Exception) {
        }
    }

    fun visibleText(nodes: List<UiNode>): String =
        nodes.map { it.label }.filter { it.isNotBlank() }.joinToString(" | ")

    fun toPrompt(nodes: List<UiNode>, w: Int, h: Int): String {
        val sb = StringBuilder()
        nodes.forEachIndexed { i, n ->
            val kind = when {
                n.editable -> "nhập"
                n.clickable -> "bấm"
                n.scrollable -> "cuộn"
                else -> "chữ"
            }
            val xr = if (w > 0) "%.2f".format(n.cx.toDouble() / w) else "0"
            val yr = if (h > 0) "%.2f".format(n.cy.toDouble() / h) else "0"
            sb.append("[").append(i).append("] ").append(kind).append(" \"").append(n.label.replace("\"", "'"))
                .append("\" id=").append(n.resId.substringAfterLast("/")).append(" @").append(xr).append(",").append(yr).append("\n")
        }
        return sb.toString()
    }

    /** Nút nhỏ nhất chứa điểm chạm (ưu tiên nút có thể bấm). */
    fun nodeAt(nodes: List<UiNode>, x: Int, y: Int): UiNode? {
        val hits = nodes.filter { x in it.left..it.right && y in it.top..it.bottom }
        return hits.filter { it.clickable || it.label.isNotBlank() }.minByOrNull { it.area }
    }
}
