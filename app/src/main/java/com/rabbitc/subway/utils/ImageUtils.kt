package com.rabbitc.subway.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * 图片工具类 — 将相册/拍照得到的图片压缩并编码为 Base64。
 *
 * <p>用于站点打卡的图片存储与 TCP 同步。图片按最长边
 * {@link #MAX_DIMENSION} 像素等比缩放，JPEG 质量 {@link #JPEG_QUALITY}，
 * 压缩后通常在 50-200KB 之间，可安全存入 SharedPreferences 并经 TCP 传输。</p>
 */
class ImageUtils private constructor() {

    companion object {
        /** 压缩后最长边像素数 */
        private const val MAX_DIMENSION = 1024
        /** JPEG 压缩质量（0-100） */
        private const val JPEG_QUALITY = 75

        /**
         * 从 Uri 读取图片，压缩后编码为 Base64 JPEG 字符串。
         *
         * @param context 上下文
         * @param uri     图片 Uri（相册或拍照结果）
         * @return Base64 字符串（不含 data: 前缀），失败返回 null
         */
        @JvmStatic
        fun compressToBase64(context: Context, uri: Uri?): String? {
            if (uri == null) return null
            return try {
                var input = context.contentResolver.openInputStream(uri) ?: return null

                // 第一次解码只取尺寸
                val opts = BitmapFactory.Options()
                opts.inJustDecodeBounds = true
                BitmapFactory.decodeStream(input, null, opts)
                try { input.close() } catch (ignored: Exception) {}

                if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

                // 计算采样率
                opts.inSampleSize = calculateSampleSize(opts.outWidth, opts.outHeight)
                opts.inJustDecodeBounds = false

                // 第二次解码为位图
                input = context.contentResolver.openInputStream(uri) ?: return null
                val decoded = BitmapFactory.decodeStream(input, null, opts)
                try { input.close() } catch (ignored: Exception) {}
                var bitmap = decoded ?: return null

                // 尺寸仍超限时等比缩放
                val maxSide = Math.max(bitmap.width, bitmap.height)
                if (maxSide > MAX_DIMENSION) {
                    val scale = MAX_DIMENSION.toFloat() / maxSide
                    val w = Math.round(bitmap.width * scale)
                    val h = Math.round(bitmap.height * scale)
                    val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
                    bitmap.recycle()
                    bitmap = scaled
                }

                // 压缩为 JPEG 并编码 Base64
                val bos = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)
                bitmap.recycle()
                Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        /**
         * 将 Base64 字符串解码为位图（用于显示缩略图）。
         *
         * @param base64 图片 Base64 字符串
         * @return 位图，失败返回 null
         */
        @JvmStatic
        fun decodeBase64(base64: String?): Bitmap? {
            if (base64 == null || base64.isEmpty()) return null
            return try {
                val bytes = Base64.decode(base64, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        /**
         * 计算采样率（2 的幂次），使解码后尺寸不超过目标上限。
         */
        private fun calculateSampleSize(width: Int, height: Int): Int {
            var sampleSize = 1
            while (width / (sampleSize * 2) >= MAX_DIMENSION
                || height / (sampleSize * 2) >= MAX_DIMENSION
            ) {
                sampleSize *= 2
            }
            return sampleSize
        }
    }
}
