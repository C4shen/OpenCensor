package com.opencensor.app.domain.render

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.core.net.toUri
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.media.BitmapDecoderUtils
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.withContext

/**
 * Byte-weighted LRU cache, URI loader, preloader, and keyboard-sticker file store for
 * [CensorConfig.customImageUri] and built-in vector stickers ([BuiltInStickerGenerator]).
 */
object CustomCensorBitmapCache {

    private const val TAG = "CustomCensorCache"
    private const val STICKERS_DIR = "stickers"
    private const val ORPHAN_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_CACHE_KB = 32 * 1024 // 32 MB ceiling

    private val cacheBudgetKb: Int by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        min(max(maxKb / 8, 4 * 1024), MAX_CACHE_KB)
    }

    private val memoryCache: LruCache<String, Bitmap> by lazy {
        object : LruCache<String, Bitmap>(cacheBudgetKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val decodeLock = Any()

    /**
     * Retrieves or decodes the bitmap for [uriOrKey], keyed cleanly by resolution bucket so
     * low-res preview decodes never shadow high-resolution 1080p/4K exports.
     */
    fun getBitmap(context: Context, uriOrKey: String, targetWidth: Int, targetHeight: Int): Bitmap? {
        val appContext = context.applicationContext
        val isBuiltIn = BuiltInStickerCatalog.isBuiltIn(uriOrKey)
        val reqDim = if (isBuiltIn) {
            512
        } else {
            val raw = max(max(targetWidth, targetHeight) * 2, 512).coerceAtMost(1024)
            // Bucket resolution to 256/512/1024 tiers to avoid churn during smooth pinch zoom
            when {
                raw <= 512 -> 512
                raw <= 768 -> 768
                else -> 1024
            }
        }
        val cacheKey = "$uriOrKey#$reqDim"

        synchronized(decodeLock) {
            val exact = memoryCache.get(cacheKey)
            if (exact != null && !exact.isRecycled) {
                return exact
            }
            if (!isBuiltIn) {
                for (higherBucket in listOf(768, 1024)) {
                    if (higherBucket > reqDim) {
                        val larger = memoryCache.get("$uriOrKey#$higherBucket")
                        if (larger != null && !larger.isRecycled) {
                            return larger
                        }
                    }
                }
            }
        }

        val generated = if (isBuiltIn) {
            BuiltInStickerGenerator.generate(uriOrKey)
        } else {
            cancellableRunCatching {
                BitmapDecoderUtils.decodeSampledBitmapFromUri(
                    context = appContext,
                    uri = uriOrKey.toUri(),
                    maxDimension = reqDim,
                    preferHalfStepMinimum = true,
                    applyExifOrientation = true
                )
            }.onFailure { err ->
                Log.w(TAG, "Failed to decode custom censor bitmap: $uriOrKey", err)
            }.getOrNull()
        }

        if (generated != null) {
            synchronized(decodeLock) {
                val existing = memoryCache.get(cacheKey)
                if (existing != null && !existing.isRecycled) {
                    generated.recycle()
                    return existing
                }
                memoryCache.put(cacheKey, generated)
            }
        }
        return generated
    }

    /**
     * Pre-warms all sticker/custom image bitmaps referenced by [tracks] on [Dispatchers.IO]
     * prior to starting Media3 GL export, preventing synchronous file I/O on the GL render thread.
     */
    suspend fun preloadForTracks(
        context: Context,
        tracks: List<PersonTrack>,
        targetWidth: Int,
        targetHeight: Int,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider
    ) {
        val uris = tracks.asSequence()
            .filter { it.config.isCensored && (it.config.censorType == CensorType.CUSTOM_PNG || it.config.censorType == CensorType.EMOJI) }
            .mapNotNull { it.config.customImageUri?.takeIf { u -> u.isNotBlank() } }
            .distinct()
            .toList()
        if (uris.isEmpty()) return

        val appContext = context.applicationContext
        withContext(dispatchers.io) {
            for (uriOrKey in uris) {
                getBitmap(appContext, uriOrKey, targetWidth, targetHeight)
            }
        }
    }

    /**
     * Copies a keyboard sticker URI into internal app storage so it stays readable across sessions
     * and exports. Returns `null` cleanly if the stream could not be opened or was empty.
     */
    suspend fun saveKeyboardSticker(
        context: Context,
        stickerUri: Uri,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider
    ): String? = withContext(dispatchers.io) {
        val appContext = context.applicationContext
        cancellableRunCatching {
            val input = appContext.contentResolver.openInputStream(stickerUri) ?: return@cancellableRunCatching null
            val dir = File(appContext.filesDir, STICKERS_DIR).apply { mkdirs() }
            val destFile = File(dir, "sticker_${java.util.UUID.randomUUID()}.png")
            val copiedBytes = input.use { inStream ->
                destFile.outputStream().use { outStream ->
                    inStream.copyTo(outStream)
                }
            }
            if (copiedBytes <= 0L) {
                destFile.delete()
                null
            } else {
                Uri.fromFile(destFile).toString()
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to save keyboard sticker from $stickerUri", err)
        }.getOrNull()
    }

    /**
     * Removes unreferenced sticker files older than [ORPHAN_MAX_AGE_MS] from `filesDir/stickers`.
     */
    suspend fun pruneUnusedStickers(
        context: Context,
        referencedUris: Set<String>,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider
    ) = withContext(dispatchers.io) {
        val appContext = context.applicationContext
        cancellableRunCatching {
            val dir = File(appContext.filesDir, STICKERS_DIR)
            if (!dir.exists()) return@cancellableRunCatching
            val cutoff = System.currentTimeMillis() - ORPHAN_MAX_AGE_MS
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val fileUri = Uri.fromFile(file).toString()
                if (fileUri !in referencedUris && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to prune unused stickers", err)
        }
    }
}
