package com.glassagent.android.agent.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.glassagent.android.bridge.MediaSaver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val SMALL_SIDE = 720
private const val SMALL_BITS = 2_000_000

private class Video(val seconds: Double, val width: Int, val height: Int, val sound: Boolean)

private fun look(ctx: Context, uri: Uri): Video = MediaMetadataRetriever().let { r ->
    try {
        r.setDataSource(ctx, uri)
        fun n(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0
        val turned = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
        val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        Video(n(MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0, if (turned) h else w, if (turned) w else h, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null)
    } catch (_: RuntimeException) {
        throw LocalError("Không đọc được video này.")
    } finally {
        r.release()
    }
}

/** Kiểm thử thay hàm này vì Android giả lập không có bộ mã hóa video. */
@OptIn(UnstableApi::class)
internal object VideoJob {
    var export: suspend (Context, EditedMediaItem, Transformer.Builder, File) -> Unit = ::run

    private suspend fun run(ctx: Context, item: EditedMediaItem, with: Transformer.Builder, target: File) {
        val thread = HandlerThread("video").apply { start() }
        val end = CompletableDeferred<Unit>()
        val on = Handler(thread.looper).asCoroutineDispatcher()
        var job: Transformer? = null
        try {
            withContext(on) {
                job = with.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        end.complete(Unit)
                    }

                    override fun onError(composition: Composition, result: ExportResult, error: ExportException) {
                        end.completeExceptionally(LocalError("Máy này không xử lý được video này (${error.errorCodeName})."))
                    }
                }).build().also { it.start(item, target.path) }
            }
            end.await()
        } finally {
            withContext(NonCancellable + on) { if (!end.isCompleted) job?.cancel() }
            thread.quitSafely()
        }
    }
}

/** Làm một bản mới của video trong Phim/GlassAgent, video gốc giữ nguyên. */
@OptIn(UnstableApi::class)
private suspend fun convert(
    ctx: Context, label: String, tail: String, sound: Boolean = false,
    make: (Uri, Video, Transformer.Builder) -> EditedMediaItem, done: (String, Long, Long) -> String,
): LocalReply = PickActivity.use(ctx, Pick.VIDEO) { uris ->
    val uri = uris[0]
    val video = look(ctx, uri)
    val old = runCatching { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: 0
    val temp = File.createTempFile("video", if (sound) ".m4a" else ".mp4", ctx.cacheDir)
    try {
        val with = Transformer.Builder(ctx)
        val item = make(uri, video, with)
        runBlocking { VideoJob.export(ctx, item, with, temp) }
        val name = "${Storage.nameOf(ctx, uri).substringBeforeLast('.').take(80)} $tail.${if (sound) "m4a" else "mp4"}"
        if (sound) {
            val saved = Storage.save(ctx, name, "audio/mp4") { out -> temp.inputStream().use { it.copyTo(out) } }
            Undo.push(label) { saved.delete() }
        } else {
            val sink = MediaSaver.open(ctx, name, "video/mp4")
            val made = try {
                temp.inputStream().use { it.copyTo(sink.out) }
                sink.commit()
            } catch (e: Throwable) {
                sink.abort()
                throw e
            }
            made?.let { Undo.push(label) { ctx.contentResolver.delete(it, null, null) } }
        }
        LocalReply(done((if (sound) Storage.SHOWN else "Phim/GlassAgent") + "/$name", old, temp.length()))
    } finally {
        temp.delete()
    }
}

@OptIn(UnstableApi::class)
private fun plain(uri: Uri) = EditedMediaItem.Builder(MediaItem.fromUri(uri))

/** 65.5 thành "1:05,5". */
internal fun spot(seconds: Double): String {
    val tenth = (seconds * 10).roundToInt()
    return "${tenth / 600}:${(tenth / 10 % 60).toString().padStart(2, '0')}" + if (tenth % 10 == 0) "" else ",${tenth % 10}"
}

@OptIn(UnstableApi::class)
private suspend fun cut(m: LocalMatch, ctx: Context): LocalReply {
    val from = m.args.getValue("cut").toDouble()
    val to = m.args.getValue("end").toDouble()
    if (to <= from) throw LocalError("Mốc kết thúc phải sau mốc bắt đầu nhé.")
    return convert(ctx, "Cắt đoạn video", "${spot(from)} đến ${spot(to)}".replace(':', '.'), make = { uri, video, _ ->
        if (from >= video.seconds) throw LocalError("Video này chỉ dài ${spot(video.seconds)}.")
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs((from * 1000).toLong()).setEndPositionMs((minOf(to, video.seconds) * 1000).toLong()).build()
        EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build()).build()
    }) { where, _, _ -> "Đã cắt đoạn từ ${spot(from)} đến ${spot(to)}, lưu thành $where. Video gốc giữ nguyên." }
}

/** Cỡ khung vừa đủ xem trên điện thoại: cạnh ngắn 720, giữ đúng tỷ lệ, số chẵn. */
internal fun smaller(w: Int, h: Int): Pair<Int, Int>? {
    val short = minOf(w, h)
    if (short <= SMALL_SIDE) return null
    fun even(v: Int) = (v * SMALL_SIDE.toDouble() / short / 2).roundToInt() * 2
    return even(w) to even(h)
}

@OptIn(UnstableApi::class)
private suspend fun shrink(ctx: Context): LocalReply = convert(ctx, "Nén nhẹ video", "nhẹ", make = { uri, video, with ->
    with.setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
        .setEncoderFactory(DefaultEncoderFactory.Builder(ctx).setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(SMALL_BITS).build()).build())
    // Khung nhỏ sẵn thì vẫn dựng lại để có tốc độ dữ liệu thấp hơn, thay vì chép nguyên.
    val (w, h) = smaller(video.width, video.height) ?: (video.width / 2 * 2 to video.height / 2 * 2)
    plain(uri).setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)))).build()
}) { where, old, new ->
    if (old in 1..new) "Video này vốn đã nhẹ nên bản nén không nhỏ hơn (${LocalFiles.size(new)}). Bản nén ở $where"
    else "Đã nén${if (old > 0) " từ ${LocalFiles.size(old)} xuống" else " còn"} ${LocalFiles.size(new)}, lưu thành $where. Video gốc giữ nguyên."
}

private suspend fun cover(m: LocalMatch, ctx: Context): LocalReply = PickActivity.use(ctx, Pick.VIDEO) { uris ->
    val video = look(ctx, uris[0])
    val at = m.args["cut"]?.toDouble() ?: minOf(1.0, video.seconds / 2)
    if (at > 0 && at >= video.seconds) throw LocalError("Video này chỉ dài ${spot(video.seconds)}.")
    val r = MediaMetadataRetriever()
    val frame = try {
        r.setDataSource(ctx, uris[0])
        r.getFrameAtTime((at * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
    } finally {
        r.release()
    } ?: throw LocalError("Không lấy được hình ở mốc ${spot(at)}.")
    val name = "Ảnh bìa ${Storage.stamp()}.jpg"
    val sink = MediaSaver.open(ctx, name, "image/jpeg")
    try {
        Photos.writeJpeg(frame, sink.out, 92)
        sink.commit()?.let { made -> Undo.push("Lấy ảnh bìa từ video") { ctx.contentResolver.delete(made, null, null) } }
    } catch (e: Throwable) {
        sink.abort()
        throw e
    }
    LocalReply("Đã lấy ảnh bìa, lưu thành Ảnh/GlassAgent/$name")
}

private val SPINS = mapOf("left" to (90f to "xoay 90° sang trái"), "right" to (-90f to "xoay 90° sang phải"), "upside" to (180f to "xoay 180°"))

@OptIn(UnstableApi::class)
private suspend fun spin(m: LocalMatch, ctx: Context): LocalReply {
    val (degrees, name) = SPINS.getValue(m.op) // Media3 tính góc ngược chiều kim đồng hồ
    return convert(ctx, "Xoay video", name, make = { uri, _, _ ->
        plain(uri).setEffects(Effects(emptyList(), listOf(ScaleAndRotateTransformation.Builder().setRotationDegrees(degrees).build()))).build()
    }) { where, _, _ -> "Đã $name, lưu thành $where. Video gốc giữ nguyên." }
}

/** Nhóm 12: video. Dùng bộ mã hóa có sẵn của máy nên không cần tải thêm gì. */
@OptIn(UnstableApi::class)
internal val videoActions: Map<String, LocalHandler> = mapOf(
    "111" to { m, ctx -> cut(m, ctx) },
    "112" to { _, ctx ->
        convert(ctx, "Tách âm thanh", "âm thanh", sound = true, make = { uri, video, with ->
            if (!video.sound) throw LocalError("Video này không có tiếng.")
            with.setAudioMimeType(MimeTypes.AUDIO_AAC)
            plain(uri).setRemoveVideo(true).build()
        }) { where, _, _ -> "Đã tách âm thanh, lưu thành $where. Android không có sẵn bộ tạo MP3 nên mình dùng M4A, máy nào cũng nghe được." }
    },
    "113" to { _, ctx -> shrink(ctx) },
    "116" to { _, ctx ->
        convert(ctx, "Bỏ tiếng của video", "không tiếng", make = { uri, video, _ ->
            if (!video.sound) throw LocalError("Video này vốn không có tiếng.")
            plain(uri).setRemoveAudio(true).build()
        }) { where, _, _ -> "Đã bỏ tiếng, lưu thành $where. Video gốc giữ nguyên." }
    },
    "117" to { m, ctx -> cover(m, ctx) },
    "306" to { m, ctx -> spin(m, ctx) },
    "120" to { _, ctx ->
        convert(ctx, "Đổi video sang MP4", "MP4", make = { uri, _, with ->
            with.setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
            plain(uri).build()
        }) { where, _, _ -> "Đã đổi sang MP4, lưu thành $where. Video gốc giữ nguyên." }
    },
)
