package com.glassagent.android.data

import java.io.File
import java.io.FileOutputStream

/** Ghi vào tệp tạm, đẩy hẳn xuống bộ nhớ rồi mới thay tệp cũ: máy tắt giữa chừng thì vẫn còn nguyên bản trước. */
fun File.writeSafely(text: String) {
    val part = File(parentFile, "$name.tmp")
    FileOutputStream(part).use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    if (!part.renameTo(this)) {
        writeText(text)
        part.delete()
    }
}

/** Tệp đọc không được thì cất sang tên khác thay vì để lần lưu sau ghi đè mất dữ liệu. */
fun File.setAside() {
    if (exists()) renameTo(File(parentFile, "$name.hong"))
}
