package com.glassagent.android.agent.local

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Thứ cần người dùng chọn trước khi làm việc. */
enum class Pick(val what: String) { IMAGES("ảnh"), FILES("tệp"), SCAN("trang"), PDFS("tệp PDF"), VIDEO("video"), CODE("mã QR") }

/** Máy không có trình quét giấy tờ (thiếu Dịch vụ Google Play). */
class NoScanner : Exception()

/**
 * Cửa sổ trong suốt chỉ để mở trình chọn ảnh, video, tệp hoặc máy quét của hệ thống rồi trả kết quả về.
 * Mở được từ cả app lẫn khung trợ lý. Bấm quay lại nghĩa là không chọn gì.
 */
class PickActivity : ComponentActivity() {
    private val images = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { finishWith(it) }
    private val files = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { finishWith(it) }
    private val video = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { finishWith(listOfNotNull(it)) }
    private val code = registerForActivityResult(ScanContract()) { r -> finishWith(listOfNotNull(r?.contents?.let { Uri.fromParts(QR, it, null) })) }
    private val scan = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val pdf = if (r.resultCode == Activity.RESULT_OK) GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pdf?.uri else null
        finishWith(listOfNotNull(pdf))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // App vừa bị hệ thống dọn khỏi bộ nhớ: không còn ai chờ kết quả.
        if (waiting == null) return finish()
        if (savedInstanceState != null) return
        when (Pick.valueOf(intent.getStringExtra(KIND) ?: Pick.IMAGES.name)) {
            Pick.IMAGES -> images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            Pick.FILES -> files.launch(arrayOf("*/*"))
            Pick.PDFS -> files.launch(arrayOf("application/pdf"))
            Pick.VIDEO -> video.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            Pick.CODE -> code.launch(ScanOptions().setPrompt("Đưa mã vào giữa khung").setBeepEnabled(false).setOrientationLocked(false))
            Pick.SCAN -> startScan()
        }
    }

    private fun startScan() {
        val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(true).setPageLimit(30)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF).setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(this)
            .addOnSuccessListener { scan.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener {
                waiting?.completeExceptionally(NoScanner())
                finish()
            }
    }

    private fun finishWith(uris: List<Uri>) {
        // Quyền đọc đi theo cửa sổ này; xin giữ lại để còn đọc được sau khi cửa sổ đóng.
        uris.forEach { runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        waiting?.complete(uris)
        finish()
    }

    override fun onDestroy() {
        if (isFinishing) waiting?.complete(emptyList())
        super.onDestroy()
    }

    companion object {
        private const val KIND = "kind"

        /** Nội dung mã QR được trả về dưới dạng địa chỉ "qr:...". */
        const val QR = "qr"
        private var waiting: CompletableDeferred<List<Uri>>? = null

        /** Kiểm thử thay hàm này để không cần màn hình chọn thật. */
        internal var source: suspend (Context, Pick) -> List<Uri> = ::onScreen

        private suspend fun onScreen(ctx: Context, kind: Pick): List<Uri> {
            waiting?.complete(emptyList())
            val mine = CompletableDeferred<List<Uri>>()
            waiting = mine
            try {
                if (!open(ctx, Intent(ctx, PickActivity::class.java).putExtra(KIND, kind.name))) throw LocalError("Không mở được màn hình chọn. Bạn mở GlassAgent rồi thử lại nhé.")
                return mine.await()
            } finally {
                if (waiting === mine) waiting = null
            }
        }

        /** Cho người dùng chọn rồi chạy [job] trên luồng nền. Không chọn gì thì dừng nhẹ nhàng. [keep]: còn đọc tệp sau khi [job] xong, như lúc gửi sang máy khác. */
        suspend fun <T> use(ctx: Context, kind: Pick, keep: Boolean = false, job: (List<Uri>) -> T): T {
            val uris = source(ctx, kind)
            if (uris.isEmpty()) throw LocalError(if (kind == Pick.SCAN) "Bạn chưa quét trang nào." else if (kind == Pick.CODE) "Chưa quét được mã nào." else "Bạn chưa chọn ${kind.what} nào.")
            return withContext(Dispatchers.IO) {
                try {
                    job(uris)
                } finally {
                    if (!keep) uris.forEach { u ->
                        if (u.scheme == "file" && u.path.orEmpty().startsWith(ctx.cacheDir.path)) File(u.path!!).delete()
                        runCatching { ctx.contentResolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    }
                }
            }
        }
    }
}
