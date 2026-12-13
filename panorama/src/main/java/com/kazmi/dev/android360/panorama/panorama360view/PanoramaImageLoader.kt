package com.kazmi.dev.android360.panorama.panorama360view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/** Decodes a [PanoramaSource] into a software bitmap of at most [maxDimension] on its longest side. */
internal object PanoramaImageLoader {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    suspend fun load(context: Context, source: PanoramaSource, maxDimension: Int): Bitmap = withContext(Dispatchers.IO) {
        when (source) {
            is PanoramaSource.Bitmap -> ensureSoftware(source.bitmap)
            is PanoramaSource.Url -> decode(ImageDecoder.createSource(download(source.url)), maxDimension)
            is PanoramaSource.UriSource -> {
                val scheme = source.uri.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") {
                    decode(ImageDecoder.createSource(download(source.uri.toString())), maxDimension)
                } else {
                    decode(ImageDecoder.createSource(context.contentResolver, source.uri), maxDimension)
                }
            }
            is PanoramaSource.Resource -> decode(ImageDecoder.createSource(context.resources, source.resId), maxDimension)
            is PanoramaSource.FileSource -> decode(ImageDecoder.createSource(source.file), maxDimension)
        }
    }

    /** A hardware bitmap can't be uploaded through GLUtils, so copy it to normal memory. */
    fun ensureSoftware(bitmap: Bitmap): Bitmap {
        require(!bitmap.isRecycled) { "Bitmap is recycled" }
        return if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("Could not copy hardware bitmap")
        } else {
            bitmap
        }
    }

    private suspend fun decode(source: ImageDecoder.Source, maxDimension: Int): Bitmap {
        coroutineContext.ensureActive()
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
        }
    }

    private suspend fun download(address: String): ByteBuffer {
        val uri = Uri.parse(address)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") throw IOException("Unsupported URL: $address")
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $address")
            val out = java.io.ByteArrayOutputStream(max(connection.contentLength, 64 * 1024))
            val buffer = ByteArray(32 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
            }
            return ByteBuffer.wrap(out.toByteArray())
        } finally {
            connection.disconnect()
        }
    }
}
