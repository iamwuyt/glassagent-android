package com.glassagent.android.bridge

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Cho ứng dụng khác đọc đúng một tệp khi người dùng bảo mở, kèm quyền tạm trong lệnh mở. */
class SharedFiles : FileProvider() {
    companion object {
        fun uri(ctx: Context, file: File): Uri = getUriForFile(ctx, "${ctx.packageName}.files", file)
    }
}
