package com.rabbitc.subway.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 地图数据加载器，负责从 assets 和内部存储中加载地铁数据文件。
 *
 * <p>支持的文件格式，按文件头自动识别：</p>
 * <ul>
 *   <li><b>.bmetro</b> — gzip 压缩的线网 JSON</li>
 *   <li><b>.json</b> — 纯文本线网 JSON</li>
 * </ul>
 *
 * <p>离线瓦片底图功能已移除；地图包就是 gzip 压缩的线网数据，不再有 zip/basemap。</p>
 *
 * <p>加载策略（按优先级，无磁盘缓存副本）：</p>
 * <ol>
 *   <li>加载上次使用的地图（SharedPreferences 记录的名字）</li>
 *   <li>按文件名字典序尝试内部存储中的用户文件（导入/实测副本）</li>
 *   <li>按文件名字典序尝试 assets 中的内置地图</li>
 * </ol>
 *
 * <p>内置地图永远直接读 assets，不再往 {@code files/maps/} 写副本，也不再靠
 * 副本长度比对来判断是否过期。全局 {@link DataCache} 只承载“当前已加载地图”的
 * 运行时索引，不承担文件级缓存职责。</p>
 *
 * <p>该类的所有方法均为静态方法，不可实例化。</p>
 *
 * @see DataCache
 * @see DataParser
 */
class DataLoader private constructor() {

    /** 地图文件格式：gzip 压缩的 JSON，或纯 JSON 文本 */
    private enum class Kind { GZIP, JSON, UNKNOWN }

    companion object {
        private const val TAG = "DataLoader"
        private const val PREF_NAME = "subway_weights"
        private const val KEY_LAST_MAP_FILE = "last_map_file"
        /** 用户导入的文件名集合：这些文件不参与“内置地图缓存副本”的自动刷新 */
        private const val KEY_IMPORTED = "imported_map_names"
        private const val MAPS_DIR = "maps"
        private const val ASSET_MAP_DIR = "map"

        // ======================== 公共入口 ========================

        /**
         * 加载地铁地图数据，是数据加载的唯一入口。
         *
         * <p>依次尝试：上次使用的地图、内部存储的用户文件（名字典序）、assets 内置地图
         * （名字典序）。每次调用都真正读一次源并重建运行时索引，不因为进程内已有数据
         * 就跳过；调用方负责只在需要加载时调用。</p>
         *
         * @param context Android 上下文，用于访问 SharedPreferences 和文件系统
         * @return {@code true} 如果数据加载成功，{@code false} 如果所有来源均加载失败
         */
        @JvmStatic
        fun loadData(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val active = prefs.getString(KEY_LAST_MAP_FILE, null)
            if (active != null && active.isNotEmpty() && loadMapByName(context, active)) {
                return true
            }

            val internalFiles = getMapsDir(context).listFiles { _, name ->
                name.endsWith(".json") || name.endsWith(".bmetro")
            }
            if (internalFiles != null) {
                val fileList = ArrayList<File>()
                fileList.addAll(internalFiles)
                fileList.sortBy { it.name }
                for (file in fileList) {
                    if (loadMapByName(context, file.name)) return true
                }
            }

            for (assetName in getAssetFiles(context)) {
                if (loadMapByName(context, assetName)) return true
            }
            return false
        }

        // ======================== 文件操作 ========================

        /**
         * 将 JSON 字符串保存为地图文件到内部存储的 maps 目录。
         *
         * @param context  Android 上下文
         * @param fileName 文件名（如 "beijing.json"）
         * @param json     JSON 格式的地图数据字符串
         */
        @JvmStatic
        fun saveMapToInternalStorage(context: Context, fileName: String, json: String) {
            val mapsDir = getMapsDir(context)
            if (!mapsDir.exists() && !mapsDir.mkdirs()) {
                Log.e(TAG, "无法创建地图目录: " + mapsDir.absolutePath)
                return
            }
            val destFile = File(mapsDir, fileName)
            try {
                FileOutputStream(destFile).use { fos ->
                    fos.write(json.toByteArray(Charset.defaultCharset()))
                    fos.flush()
                    Log.d(TAG, "保存地图成功: " + fileName)
                }
            } catch (e: Exception) {
                Log.e(TAG, "保存地图失败: " + fileName, e)
            }
        }

        /**
         * 将原始字节数组保存为地图文件到内部存储的 maps 目录。
         *
         * <p>主要用于保存 .bmetro 格式的压缩数据文件。</p>
         *
         * @param context  Android 上下文
         * @param fileName 文件名（如 "beijing.bmetro"）
         * @param data     原始字节数据
         */
        // 新增：保存字节数组（用于 .bmetro）
        @JvmStatic
        fun saveMapBytesToInternalStorage(context: Context, fileName: String, data: ByteArray) {
            val mapsDir = getMapsDir(context)
            if (!mapsDir.exists() && !mapsDir.mkdirs()) {
                Log.e(TAG, "无法创建地图目录: " + mapsDir.absolutePath)
                return
            }
            val destFile = File(mapsDir, fileName)
            try {
                FileOutputStream(destFile).use { fos ->
                    fos.write(data)
                    fos.flush()
                    Log.d(TAG, "保存地图二进制成功: " + fileName)
                }
            } catch (e: Exception) {
                Log.e(TAG, "保存地图二进制失败: " + fileName, e)
            }
        }

        /**
         * 把地图导出成 gzip 压缩的 {@code .bmetro}（线网 JSON）。
         *
         * <p>行为：</p>
         * <ul>
         *   <li>源文件已经是 gzip .bmetro → 原样复制，保证一字节不改</li>
         *   <li>源文件是 .json → 现压成 gzip .bmetro</li>
         * </ul>
         *
         * @param context      Android 上下文
         * @param fileName     要导出的文件名（内部存储文件，或 assets 里的内置地图）
         * @param outputStream 目标输出流（调用方负责关闭）
         * @return {@code true} 导出成功
         */
        @JvmStatic
        fun exportMapToStream(context: Context, fileName: String, outputStream: OutputStream): Boolean {
            try {
                val srcFile = File(getMapsDir(context), fileName)

                // 已经是 gzip 包，直接搬字节。
                if (srcFile.exists() && kindOf(srcFile) == Kind.GZIP) {
                    FileInputStream(srcFile).use { input ->
                        copyStream(input, outputStream)
                    }
                    outputStream.flush()
                    Log.d(TAG, "导出成功，原样复制 gzip 包: " + fileName)
                    return true
                }

                // 取出线网 JSON（内部存储或 assets）
                val mapJson: String
                if (srcFile.exists()) {
                    mapJson = readMapJsonFromFile(srcFile)
                } else {
                    val raw = context.assets.open(ASSET_MAP_DIR + "/" + fileName).use { stream ->
                        readBytesFromStream(stream)
                    }
                    mapJson = readMapJsonFromBytes(raw)
                }

                // gzip 压缩写出
                GZIPOutputStream(outputStream).use { gz ->
                    gz.write(mapJson.toByteArray(StandardCharsets.UTF_8))
                }
                Log.d(TAG, "导出成功 gzip .bmetro: " + fileName)
                return true
            } catch (e: Exception) {
                Log.e(TAG, "导出失败: " + fileName, e)
                return false
            }
        }

        /**
         * 从输入流导入地图文件到内部存储，返回实际落盘的文件名。
         *
         * <p>格式以文件头为准，后缀只作参考：</p>
         * <ul>
         *   <li>gzip → 原样存为 {@code <名>.bmetro}</li>
         *   <li>纯 JSON → 校验后存为 {@code <名>.json}</li>
         * </ul>
         *
         * @param context     Android 上下文
         * @param inputStream 输入流（调用方负责关闭）
         * @param fileName    原始文件名，只用来推导目标文件名
         * @return 实际保存的文件名；失败返回 {@code null}
         */
        @JvmStatic
        fun importMap(context: Context, inputStream: InputStream, fileName: String): String? {
            try {
                val allBytes = readBytesFromStream(inputStream)
                if (allBytes.isEmpty()) {
                    Log.e(TAG, "导入文件为空")
                    return null
                }

                var base = stripExtension(fileName)
                if (base.isEmpty()) {
                    base = "imported_" + System.currentTimeMillis()
                }

                // 后缀不可信，一切以文件头为准。
                val saved: String
                when (kindOf(allBytes, allBytes.size)) {
                    Kind.GZIP -> {
                        // 只收 v2 地图：stations 必须是数组，v1 结构没有解析器可用。
                        val json = readMapJsonFromBytes(allBytes)
                        if (!isV2Document(json)) {
                            Log.e(TAG, "导入失败：不是 v2 地图，stations 必须是数组")
                            return null
                        }
                        saved = base + ".bmetro"
                        saveMapBytesToInternalStorage(context, saved, allBytes)
                        Log.d(TAG, "导入成功 gzip .bmetro: " + saved)
                    }
                    Kind.JSON -> {
                        val json = String(allBytes, StandardCharsets.UTF_8)
                        if (!isV2Document(json)) {
                            Log.e(TAG, "导入失败：不是 v2 地图，stations 必须是数组")
                            return null
                        }
                        saved = base + ".json"
                        saveMapToInternalStorage(context, saved, json)
                        Log.d(TAG, "导入成功，纯 JSON: " + saved)
                    }
                    else -> {
                        Log.e(TAG, "无法识别的文件格式: " + fileName)
                        return null
                    }
                }
                // 记下来，别让它被"内置地图缓存副本"的刷新逻辑顶掉。
                markUserImported(context, saved)
                return saved
            } catch (e: Exception) {
                Log.e(TAG, "导入失败: " + fileName, e)
                return null
            }
        }

        /**
         * 删除内部存储中的指定地图文件。
         *
         * @param context  Android 上下文
         * @param fileName 要删除的文件名
         * @return {@code true} 如果文件存在且删除成功，{@code false} 否则
         */
        @JvmStatic
        fun deleteMapFile(context: Context, fileName: String): Boolean {
            val file = File(getMapsDir(context), fileName)
            if (file.exists()) {
                val deleted = file.delete()
                if (deleted) {
                    Log.d(TAG, "删除成功: " + fileName)
                    unmarkUserImported(context, fileName)
                } else {
                    Log.e(TAG, "删除失败: " + fileName)
                }
                return deleted
            }
            return false
        }

        // ======================== 查询 ========================

        /**
         * 获取内部存储中存放地图文件的 maps 目录。
         *
         * @param context Android 上下文
         * @return maps 目录的 File 对象
         */
        @JvmStatic
        fun getMapsDir(context: Context): File {
            return File(context.filesDir, MAPS_DIR)
        }

        /**
         * 获取所有可用的地图文件列表，包括内部存储文件和 assets 中文件。
         *
         * <p>结果按文件名字典序排列，内部存储文件优先于同名的 assets 文件。</p>
         *
         * @param context Android 上下文
         * @return 可用地图文件信息列表
         * @see MapFileInfo
         */
        @JvmStatic
        fun getAvailableMaps(context: Context): List<MapFileInfo> {
            val result = ArrayList<MapFileInfo>()

            // 内部存储文件（.json 和 .bmetro）
            val mapsDir = getMapsDir(context)
            val internalFiles = mapsDir.listFiles { _, name ->
                name.endsWith(".json") || name.endsWith(".bmetro")
            }
            if (internalFiles != null) {
                for (f in internalFiles) {
                    result.add(MapFileInfo(f.name, true, f.length()))
                }
            }

            // assets 文件（仅 .json，可扩展）
            val assetFiles = getAssetFiles(context)
            for (name in assetFiles) {
                var exists = false
                for (info in result) {
                    if (info.fileName == name) {
                        exists = true
                        break
                    }
                }
                if (!exists) {
                    result.add(MapFileInfo(name, false, 0))
                }
            }

            result.sortBy { it.fileName }
            return result
        }

        // ======================== 核心加载 ========================

        /**
         * 按文件名加载地图数据。
         *
         * <p>内置地图（assets/map 里同名文件）直接读 assets，且会顺手删掉早期版本
         * 留下的同名磁盘副本；用户导入或实测产生的文件才从内部存储读取，并允许
         * 同名覆盖内置地图。</p>
         *
         * @param context  Android 上下文
         * @param fileName 地图文件名
         * @return {@code true} 如果加载并解析成功，{@code false} 否则
         * @see DataParser#parse()
         */
        @JvmStatic
        fun loadMapByName(context: Context, fileName: String?): Boolean {
            if (fileName == null || fileName.isEmpty()) return false
            val assetRaw = readAssetBytes(context, fileName)
            val builtIn = assetRaw != null
            val internalFile = File(getMapsDir(context), fileName)

            // 内置地图不再落盘缓存：历史版本留下的副本直接清掉，避免它盖住新的 assets 数据。
            if (builtIn && !isUserImported(context, fileName) && internalFile.exists()
                && !internalFile.delete()
            ) {
                Log.w(TAG, "旧内置地图副本删除失败: " + fileName)
            }

            // 用户文件（含同名覆盖）优先；内置地图则直接走 assets。
            if (!builtIn || isUserImported(context, fileName)) {
                try {
                    if (internalFile.exists() && parseAndCache(
                            readMapJsonFromFile(internalFile), context, fileName
                        )
                    ) {
                        return true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "内部地图读取失败: " + fileName, e)
                }
            }

            if (!builtIn) return false
            return try {
                val raw = assetRaw ?: return false
                parseAndCache(readMapJsonFromBytes(raw), context, fileName)
            } catch (e: Exception) {
                Log.e(TAG, "从 assets 加载失败: " + fileName, e)
                false
            }
        }

        /**
         * 标记这个文件名是用户导入的（而不是内置地图的缓存副本），刷新逻辑会绕开它。
         *
         * @param context  Android 上下文
         * @param fileName 文件名
         */
        @JvmStatic
        fun markUserImported(context: Context, fileName: String?) {
            if (fileName == null || fileName.isEmpty()) return
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet(KEY_IMPORTED, Collections.emptySet<String>()) ?: emptySet()
            val names = HashSet(existing)
            if (names.add(fileName)) {
                prefs.edit().putStringSet(KEY_IMPORTED, names).apply()
            }
        }

        /**
         * 取消“用户导入”标记（删除文件时调用）。
         *
         * @param context  Android 上下文
         * @param fileName 文件名
         */
        @JvmStatic
        fun unmarkUserImported(context: Context, fileName: String?) {
            if (fileName == null || fileName.isEmpty()) return
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet(KEY_IMPORTED, Collections.emptySet<String>()) ?: emptySet()
            val names = HashSet(existing)
            if (names.remove(fileName)) {
                prefs.edit().putStringSet(KEY_IMPORTED, names).apply()
            }
        }

        /**
         * 判断用户imported是否成立。
         *
         * @param context 上下文
         * @param fileName 文件名称 参数
         * @return 是否满足条件
         */
        private fun isUserImported(context: Context, fileName: String): Boolean {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return (prefs.getStringSet(KEY_IMPORTED, Collections.emptySet<String>()) ?: emptySet()).contains(fileName)
        }

        /**
         * 读 assets/map 下的地图文件。
         *
         * @param context  Android 上下文
         * @param fileName 文件名
         * @return 文件字节；assets 里没有这个文件返回 {@code null}
         */
        private fun readAssetBytes(context: Context, fileName: String): ByteArray? {
            return try {
                context.assets.open(ASSET_MAP_DIR + "/" + fileName).use { stream ->
                    readBytesFromStream(stream)
                }
            } catch (e: Exception) {
                null
            }
        }

        // ======================== 私有辅助 ========================

        /** 只接受 v2 文档：stations 为数组；v1 的解析器已移除。 */
        private fun isV2Document(json: String): Boolean {
            return try {
                org.json.JSONObject(json).getJSONArray("stations") != null
            } catch (e: Exception) {
                false
            }
        }

        /** 按文件头判断格式：1F 8B = gzip，跳过 BOM/空白后以 { 开头 = JSON */
        private fun kindOf(head: ByteArray, length: Int): Kind {
            if (length >= 2 && (head[0].toInt() and 0xFF) == 0x1F && (head[1].toInt() and 0xFF) == 0x8B) {
                return Kind.GZIP
            }
            for (i in 0 until length) {
                val b = head[i].toInt() and 0xFF
                if (b == 0xEF || b == 0xBB || b == 0xBF || b == ' '.code || b == '\r'.code
                    || b == '\n'.code || b == '\t'.code
                ) {
                    continue
                }
                return if (b == '{'.code) Kind.JSON else Kind.UNKNOWN
            }
            return Kind.UNKNOWN
        }

        /**
         * kind的。
         *
         * @param file 文件
         * @return Kind 实例
         */
        private fun kindOf(file: File): Kind {
            return try {
                FileInputStream(file).use { input ->
                    val head = ByteArray(8)
                    val n = input.read(head)
                    if (n <= 0) Kind.UNKNOWN else kindOf(head, n)
                }
            } catch (e: IOException) {
                Kind.UNKNOWN
            }
        }

        /** 从字节取出线网 JSON 文本（gzip 解压或纯文本） */
        @Throws(IOException::class)
        private fun readMapJsonFromBytes(all: ByteArray): String {
            if (kindOf(all, all.size) == Kind.GZIP) {
                GZIPInputStream(ByteArrayInputStream(all)).use { gz ->
                    val baos = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val len = gz.read(buffer)
                        if (len <= 0) break
                        baos.write(buffer, 0, len)
                    }
                    return String(baos.toByteArray(), StandardCharsets.UTF_8)
                }
            }
            return String(all, StandardCharsets.UTF_8)
        }

        /**
         * 读取地图JSON从文件。
         *
         * @param file 文件
         * @return 结果字符串
         */
        @Throws(IOException::class)
        private fun readMapJsonFromFile(file: File): String {
            return readMapJsonFromBytes(readBytesFromFile(file))
        }

        /**
         * 解析 JSON 数据并填充缓存，同时记录使用的文件名到 SharedPreferences。
         *
         * @param json     JSON 格式的地图数据字符串
         * @param context  Android 上下文
         * @param fileName 当前使用的文件名
         * @return {@code true} 如果解析成功，{@code false} 否则
         */
        private fun parseAndCache(json: String, context: Context, fileName: String): Boolean {
            val cache = DataCache.getInstance()
            val previousJson = cache.jsonData
            try {
                // 解析前清理旧地图，防止新旧城市的索引混在一起。
                cache.clear()
                cache.jsonData = json
                DataParser.parse()
                // 只有完整解析成功后才记录“上次使用文件”。
                saveLastMapFile(context, fileName)
                return true
            } catch (e: Exception) {
                cache.clear()
                if (previousJson != null) {
                    try {
                        cache.jsonData = previousJson
                        DataParser.parse()
                    } catch (restoreError: Exception) {
                        cache.clear()
                        Log.e(TAG, "恢复原地图失败", restoreError)
                    }
                }
                Log.e(TAG, "解析地图失败", e)
                return false
            }
        }

        /**
         * 保存最近一次成功加载的地图文件名到 SharedPreferences。
         *
         * @param context  Android 上下文
         * @param fileName 文件名
         */
        private fun saveLastMapFile(context: Context, fileName: String) {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_LAST_MAP_FILE, fileName).apply()
        }

        /**
         * 获取 assets/map 目录下所有 .json 和 .bmetro 文件列表，按文件名字典序排列。
         *
         * @param context Android 上下文
         * @return 文件名列表（仅文件名，不含路径）
         */
        @JvmStatic
        fun getActiveMapName(context: Context): String? {
            return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LAST_MAP_FILE, null)
        }

        /**
         * 获取asset文件。
         *
         * @param context 上下文
         * @return 结果列表
         */
        private fun getAssetFiles(context: Context): List<String> {
            return try {
                val assetsFiles = context.assets.list("map")
                if (assetsFiles == null) return Collections.emptyList()
                val jsonFiles = ArrayList<String>()
                for (name in assetsFiles) {
                    if (name.endsWith(".json") || name.endsWith(".bmetro")) {
                        jsonFiles.add(name)
                    }
                }
                Collections.sort(jsonFiles)
                jsonFiles
            } catch (e: Exception) {
                Log.e(TAG, "读取 assets 目录失败", e)
                Collections.emptyList()
            }
        }

        /**
         * 读取文件全部字节。
         *
         * @param file 目标文件
         * @return 文件的完整字节数组
         * @throws IOException 读取失败时抛出
         */
        // 读取文件全部字节
        @Throws(IOException::class)
        private fun readBytesFromFile(file: File): ByteArray {
            FileInputStream(file).use { fis ->
                return readBytesFromStream(fis)
            }
        }

        /**
         * 将输入流中的所有字节读入字节数组。
         *
         * @param is 输入流
         * @return 包含流中所有字节的数组
         * @throws IOException 读取失败时抛出
         */
        @Throws(IOException::class)
        private fun readBytesFromStream(input: InputStream): ByteArray {
            val baos = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val len = input.read(buffer)
                if (len <= 0) break
                baos.write(buffer, 0, len)
            }
            return baos.toByteArray()
        }

        /** 去掉目录和扩展名，只留文件名主干 */
        private fun stripExtension(fileName: String?): String {
            if (fileName == null) return ""
            var name = fileName.trim()
            val slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'))
            if (slash >= 0) name = name.substring(slash + 1)
            val dot = name.lastIndexOf('.')
            if (dot > 0) name = name.substring(0, dot)
            return name.trim()
        }

        /**
         * copy流。
         *
         * @param input 输入流 参数
         * @param out out 参数
         */
        @Throws(IOException::class)
        private fun copyStream(input: InputStream, out: OutputStream) {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val len = input.read(buffer)
                if (len <= 0) break
                out.write(buffer, 0, len)
            }
        }
    }
}
