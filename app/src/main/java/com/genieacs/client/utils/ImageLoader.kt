package com.genieacs.client.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object ImageLoader {
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSize = (maxMemory / 8).coerceAtLeast(1024)
    private val memoryCache = object : LruCache<String, Bitmap>(cacheSize) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
            return bitmap.byteCount / 1024
        }
    }

    private fun md5(str: String): String {
        return try {
            val digest = MessageDigest.getInstance("MD5")
            val bytes = digest.digest(str.toByteArray())
            bytes.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            str.hashCode().toString()
        }
    }

    suspend fun fetchBitmap(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        memoryCache.get(url)?.let { return it }

        val bitmap = withContext(Dispatchers.IO) {
            try {
                val cacheDir = File(context.cacheDir, "brand_logos")
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val diskFile = File(cacheDir, md5(url) + ".png")

                if (diskFile.exists() && diskFile.length() > 0) {
                    BitmapFactory.decodeFile(diskFile.absolutePath)
                } else {
                    val request = Request.Builder().url(url).build()
                    val response = client.newCall(request).execute()
                    if (!response.isSuccessful) return@withContext null
                    val bytes = response.body?.bytes() ?: return@withContext null
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (decoded != null) {
                        try {
                            FileOutputStream(diskFile).use { it.write(bytes) }
                        } catch (_: Exception) {}
                    }
                    decoded
                }
            } catch (_: Exception) {
                null
            }
        }

        if (bitmap != null) {
            memoryCache.put(url, bitmap)
        }
        return bitmap
    }

    fun loadImage(
        context: Context,
        url: String,
        target: ImageView,
        placeholder: Int? = null,
        onSuccess: ((Bitmap) -> Unit)? = null,
        onError: ((Exception) -> Unit)? = null
    ) {
        if (url.isBlank()) {
            placeholder?.let { target.setImageResource(it) }
            return
        }

        // Check memory cache first
        val cached = memoryCache.get(url)
        if (cached != null) {
            target.setImageBitmap(cached)
            onSuccess?.invoke(cached)
            return
        }

        placeholder?.let { target.setImageResource(it) }

        val scope = CoroutineScope(Dispatchers.Main)
        val tag = url
        target.tag = tag

        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val cacheDir = File(context.cacheDir, "brand_logos")
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    val diskFile = File(cacheDir, md5(url) + ".png")

                    if (diskFile.exists() && diskFile.length() > 0) {
                        BitmapFactory.decodeFile(diskFile.absolutePath)
                    } else {
                        val request = Request.Builder().url(url).build()
                        val response = client.newCall(request).execute()
                        if (!response.isSuccessful) {
                            throw Exception("HTTP ${response.code}")
                        }
                        val bytes = response.body?.bytes() ?: throw Exception("Empty body")
                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (decoded != null) {
                            try {
                                FileOutputStream(diskFile).use { it.write(bytes) }
                            } catch (_: Exception) {}
                        }
                        decoded
                    }
                }

                if (bitmap != null) {
                    memoryCache.put(url, bitmap)
                    if (target.tag == tag) {
                        target.setImageBitmap(bitmap)
                    }
                    onSuccess?.invoke(bitmap)
                } else {
                    onError?.invoke(Exception("Decode bitmap returned null"))
                }
            } catch (e: Exception) {
                onError?.invoke(e)
            }
        }
    }
}
