package io.github.blackwellcode.streamvault.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.TwitchParsing
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Image address for a channel name: first your own channels, otherwise the server's Twitch search. */
class AvatarUrls(
    private val channels: suspend () -> ApiResult<ChannelList>,
    private val search: suspend (login: String) -> ApiResult<String?>,
) {
    private val known = ConcurrentHashMap<String, String>()

    /** [name]: archive name or Twitch login; null if the server knows no picture. */
    suspend fun find(name: String): String? {
        val key = name.lowercase(Locale.ROOT)
        known[key]?.let { return it }
        (channels() as? ApiResult.Ok)?.value?.channels?.forEach { c ->
            val url = c.avatarUrl?.takeIf { it.isNotBlank() } ?: return@forEach
            known[c.name.lowercase(Locale.ROOT)] = url
            known[c.liveKey.lowercase(Locale.ROOT)] = url
        }
        known[key]?.let { return it }
        if (!TwitchParsing.isLogin(key)) return null
        return (search(key) as? ApiResult.Ok)?.value?.also { known[key] = it }
    }

    /** The picture could not be loaded: fetch the address again next time. */
    fun forget(name: String) {
        known.remove(name.lowercase(Locale.ROOT))
    }
}

/** Streamer pictures for notifications; same source and same picture store as in the UI. */
class StreamerPictures(private val context: Context, private val urls: AvatarUrls) {

    /** Channel picture; null if none can be obtained (then the alert shows the initial letter). */
    suspend fun of(channel: Channel): Bitmap? =
        channel.avatarUrl?.takeIf { it.isNotBlank() }?.let { load(it) } ?: of(channel.liveKey)

    suspend fun of(name: String): Bitmap? {
        val url = urls.find(name) ?: return null
        return load(url).also { if (it == null) urls.forget(name) }
    }

    private suspend fun load(url: String): Bitmap? {
        val request = ImageRequest.Builder(context).data(url).size(SIZE).allowHardware(false).build()
        return when (val result = SingletonImageLoader.get(context).execute(request)) {
            is SuccessResult -> result.image.toBitmap()
            is ErrorResult -> {
                Log.e(TAG, "Streamer picture could not be loaded", result.throwable)
                null
            }
        }
    }

    companion object {
        private const val TAG = "StreamerPictures"
        private const val SIZE = 256
        private const val SCHEME = "streamvault-avatar"

        /** How long an alert may wait for its picture. */
        const val TIMEOUT_MS = 5_000L

        /** Picture address for the media session; only [loader] turns it into a picture. */
        fun artworkUri(name: String): Uri = Uri.fromParts(SCHEME, name, null)

        /** Cropped round; without [picture], the initial letter of [name]. */
        fun round(picture: Bitmap?, name: String): Bitmap {
            val out = createBitmap(SIZE, SIZE)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val half = SIZE / 2f
            if (picture != null) {
                val side = minOf(picture.width, picture.height)
                val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
                paint.shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(android.graphics.Matrix().apply { setScale(SIZE.toFloat() / side, SIZE.toFloat() / side) })
                }
                canvas.drawCircle(half, half, half, paint)
                return out
            }
            paint.color = LETTER_BACKGROUND
            canvas.drawCircle(half, half, half, paint)
            paint.color = Color.WHITE
            paint.textSize = SIZE * 0.5f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            val letter = if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0))).uppercase(Locale.ROOT)
            canvas.drawText(letter, half, half - (paint.ascent() + paint.descent()) / 2, paint)
            return out
        }

        private const val LETTER_BACKGROUND = 0xFF5B3FA8.toInt()
    }

    /** Picture loader of the media session: also knows the addresses from [artworkUri]. */
    @UnstableApi
    fun loader(scope: CoroutineScope, fallback: BitmapLoader): BitmapLoader = object : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = fallback.supportsMimeType(mimeType)
        override fun decodeBitmap(data: ByteArray) = fallback.decodeBitmap(data)
        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            if (uri.scheme != SCHEME) return fallback.loadBitmap(uri)
            val future = SettableFuture.create<Bitmap>()
            val job = scope.launch {
                val name = uri.schemeSpecificPart
                future.set(of(name) ?: round(null, name))
            }
            // Even a canceled request must reach the media session, otherwise it waits forever.
            job.invokeOnCompletion { if (it != null) future.setException(IOException("Streamer picture canceled", it)) }
            return future
        }
    }
}
