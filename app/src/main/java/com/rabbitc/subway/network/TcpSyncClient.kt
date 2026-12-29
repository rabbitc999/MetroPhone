package com.rabbitc.subway.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.rabbitc.subway.data.DataLoader
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * TCP 同步客户端 — 连接 MetroEditor 服务端，接收推送的地图数据并自动导入。
 *
 * <p>二进制协议（与服务端 TcpSyncServer.cs 一致，小端序）：</p>
 * <pre>
 * 帧格式: [4 bytes payload_length] [payload]
 * payload 首字节为消息类型:
 *   0x02 Welcome   — 服务端→客户端，携带服务端名称
 *   0x03 SyncData  — 服务端→客户端，携带文件名+数据
 *   0x05 Ping      — 心跳请求（双向）
 *   0x06 Pong      — 心跳响应（双向）
 *   0x07 Disconnect — 断开通知（双向）
 *   0x08 RequestRecords — 服务端→客户端，请求记录数据（打卡/行程）
 *   0x09 RecordsData    — 客户端→服务端，记录数据（UTF-8 JSON）
 *   0x0A PushRecords    — 服务端→客户端，推送记录数据（UTF-8 JSON，客户端合并入库）
 *   0x0B RecordsResult  — 客户端→服务端，记录推送/合并结果
 * </pre>
 *
 * <p>典型用法：</p>
 * <pre>{@code
 * TcpSyncClient client = new TcpSyncClient(context, callback);
 * client.connect("192.168.1.100", 28080);
 * // ... 接收数据自动导入 ...
 * client.disconnect();
 * }</pre>
 *
 * @see SyncCallback
 * @see DataLoader#importMap(Context, InputStream, String)
 */
class TcpSyncClient(context: Context, private val callback: SyncCallback) {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var serverName = ""

    // ======================== 公共 API ========================

    /**
     * 连接到 MetroEditor TCP 服务端。
     *
     * <p>异步执行，连接结果通过 {@link SyncCallback#onConnected(String)} 或
     * {@link SyncCallback#onDisconnected(String)} 回调通知。</p>
     *
     * @param host 服务端 IP 地址
     * @param port 服务端端口
     */
    fun connect(host: String, port: Int) {
        if (running.get()) {
            notifyLog("已在连接中，请先断开")
            return
        }

        running.set(true)
        executor.execute { doConnect(host, port) }
    }

    /**
     * 断开与服务端的连接。
     */
    fun disconnect() {
        running.set(false)
        closeSocket()
    }

    /**
     * 是否已连接。
     *
     * @return {@code true} 如果当前已连接到服务端
     */
    fun isConnected(): Boolean {
        return connected.get()
    }

    /**
     * 获取服务端名称。
     *
     * @return 服务端名称（连接成功后有效，否则为空字符串）
     */
    fun getServerName(): String {
        return serverName
    }

    // ======================== 连接与接收逻辑 ========================

    /**
     * 执行连接和接收循环（在后台线程运行）。
     */
    private fun doConnect(host: String, port: Int) {
        try {
            val s = Socket()
            socket = s
            s.connect(InetSocketAddress(host, port), 5000)
            s.soTimeout = 0 // 无超时，持续等待数据

            val inp = DataInputStream(s.getInputStream())
            val out = DataOutputStream(s.getOutputStream())
            input = inp
            output = out

            connected.set(true)
            notifyLog("已连接到 " + host + ":" + port)

            // 发送 HELLO
            sendHello("Android-Subway")

            // 接收循环
            while (running.get() && connected.get()) {
                // 每帧先读取长度，再按长度读取完整 payload，避免 TCP 分包造成消息边界错乱。
                val payload = readFrame()
                if (payload == null || payload.isEmpty()) {
                    break
                }

                val msgType = payload[0]
                // 类型字节只负责路由，剩余字节交给对应处理器解析具体协议。
                val body = ByteArray(payload.size - 1)
                System.arraycopy(payload, 1, body, 0, body.size)

                handleMessage(msgType, body)
            }
        } catch (e: Exception) {
            notifyLog("连接异常: " + e.message)
        } finally {
            connected.set(false)
            running.set(false)
            closeSocket()
            notifyDisconnected("连接已断开")
        }
    }

    /**
     * 处理收到的消息。
     */
    @Throws(IOException::class)
    private fun handleMessage(msgType: Byte, body: ByteArray) {
        when (msgType) {
            MSG_WELCOME -> {
                // [2 bytes name_len][name_utf8]
                if (body.size >= 2) {
                    val nameLen: Short = ((body[0].toInt() and 0xFF) or ((body[1].toInt() and 0xFF) shl 8)).toShort()
                    if (body.size >= 2 + nameLen.toInt()) {
                        serverName = String(body, 2, nameLen.toInt(), StandardCharsets.UTF_8)
                        notifyConnected(serverName)
                    }
                }
            }

            MSG_SYNC_DATA -> {
                // [2 bytes filename_len][filename_utf8][4 bytes data_len][data]
                // 地图文件导入在后台线程完成，回调统一切回主线程更新界面。
                handleSyncData(body)
            }

            MSG_PING -> sendPong()

            MSG_PONG -> {
                // 心跳响应，忽略
            }

            MSG_REQUEST_RECORDS -> {
                // 服务端请求记录数据（打卡/行程），导出并以 RECORDS_DATA 回复
                if (body.size >= 1) {
                    handleRequestRecords(body[0])
                }
            }

            MSG_PUSH_RECORDS -> {
                // 服务端推送记录数据，合并入库并以 RECORDS_RESULT 回复
                // 记录同步按站点/时间戳去重，不会覆盖本地已有内容。
                handlePushRecords(body)
            }

            MSG_DISCONNECT -> {
                notifyLog("服务端请求断开")
                running.set(false)
            }

            else -> notifyLog("未知消息类型: 0x" + Integer.toHexString(msgType.toInt() and 0xFF))
        }
    }

    /**
     * 处理 SYNC_DATA 消息：解析文件名和数据，调用 DataLoader 导入。
     */
    private fun handleSyncData(body: ByteArray) {
        try {
            if (body.size < 2) {
                sendSyncResult(false, "数据格式错误")
                return
            }

            var pos = 0
            // 小端序读取 short
            val fileNameLen: Short = ((body[pos].toInt() and 0xFF) or ((body[pos + 1].toInt() and 0xFF) shl 8)).toShort()
            pos += 2

            if (body.size < pos + fileNameLen.toInt() + 4) {
                sendSyncResult(false, "数据不完整")
                return
            }

            val fileName = String(body, pos, fileNameLen.toInt(), StandardCharsets.UTF_8)
            pos += fileNameLen.toInt()

            // 小端序读取 int
            val dataLen = (body[pos].toInt() and 0xFF) or
                ((body[pos + 1].toInt() and 0xFF) shl 8) or
                ((body[pos + 2].toInt() and 0xFF) shl 16) or
                ((body[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4

            if (body.size < pos + dataLen) {
                sendSyncResult(false, "数据长度不匹配")
                return
            }

            val data = ByteArray(dataLen)
            System.arraycopy(body, pos, data, 0, dataLen)

            notifyLog("收到数据: " + fileName + " (" + dataLen + " bytes)")

            // 通过 DataLoader 导入到内部存储
            val savedName = DataLoader.importMap(
                appContext, ByteArrayInputStream(data), fileName
            )

            val success = savedName != null
            val message = if (success) "导入成功" else "导入失败"
            sendSyncResult(success, message)
            // 后缀可能被内容修正（.json ↔ .bmetro），回调要给实际落盘的名字，
            // 否则界面那边照着原名去 loadMapByName 会找不到文件。
            notifyDataSynced(if (success) savedName else fileName, success, message)
        } catch (e: Exception) {
            Log.e(TAG, "处理同步数据失败", e)
            sendSyncResult(false, e.message ?: "处理异常")
            notifyDataSynced("unknown", false, e.message ?: "处理异常")
        }
    }

    /**
     * 处理 REQUEST_RECORDS 消息：按记录类型导出本地数据，以 RECORDS_DATA 回复服务端。
     *
     * <p>消息格式：请求 [type][1 byte recordType]；
     * 回复 [type][1 byte recordType][4 bytes json_len (小端)][json_utf8]。</p>
     *
     * @param recordType 记录类型：1=打卡，2=行程
     */
    private fun handleRequestRecords(recordType: Byte) {
        val typeName = SyncRecordCodec.name(recordType)
        val json = SyncRecordCodec.export(appContext, recordType)
        if (json.isEmpty()) {
            notifyLog("本机没有" + typeName + "，跳过")
            return
        }
        try {
            val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(1 + 1 + 4 + jsonBytes.size)
            payload[0] = MSG_RECORDS_DATA
            payload[1] = recordType
            payload[2] = (jsonBytes.size and 0xFF).toByte()
            payload[3] = ((jsonBytes.size shr 8) and 0xFF).toByte()
            payload[4] = ((jsonBytes.size shr 16) and 0xFF).toByte()
            payload[5] = ((jsonBytes.size shr 24) and 0xFF).toByte()
            System.arraycopy(jsonBytes, 0, payload, 6, jsonBytes.size)
            sendFrame(payload)
            notifyLog("已发送" + typeName + " (" + jsonBytes.size + " bytes)")
        } catch (e: IOException) {
            Log.e(TAG, "发送" + typeName + "失败", e)
            notifyLog("发送" + typeName + "失败: " + e.message)
        }
    }

    /**
     * 处理 PUSH_RECORDS 消息：解析服务端推送的记录 JSON，合并入库后以 RECORDS_RESULT 回复。
     *
     * <p>消息格式：推送 [type][1 byte recordType][4 bytes json_len (小端)][json_utf8]；
     * 回复 [type][1 byte recordType][1 byte success][2 bytes msg_len (小端)][msg_utf8]。</p>
     */
    private fun handlePushRecords(body: ByteArray) {
        var resultMsg = ""
        var success = false
        val recordType = if (body.size >= 1) body[0] else RECORD_TYPE_CHECKIN

        try {
            if (body.size < 5) {
                resultMsg = "数据格式错误"
            } else {
                // 小端序读取 int
                val jsonLen = (body[1].toInt() and 0xFF) or
                    ((body[2].toInt() and 0xFF) shl 8) or
                    ((body[3].toInt() and 0xFF) shl 16) or
                    ((body[4].toInt() and 0xFF) shl 24)
                if (body.size < 5 + jsonLen) {
                    resultMsg = "数据长度不匹配"
                } else {
                    val json = String(body, 5, jsonLen, StandardCharsets.UTF_8)
                    val result = SyncRecordCodec.merge(appContext, recordType, json)
                    success = result.ok
                    resultMsg = result.message
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "处理推送记录失败", e)
            resultMsg = "处理异常: " + (e.message ?: "unknown")
        }

        sendRecordsResult(recordType, success, resultMsg)
        notifyLog((if (success) "" else "") + resultMsg)
    }

    /**
     * 发送 RECORDS_RESULT 消息:
     * [type][1 byte recordType][1 byte success][2 bytes msg_len (小端)][msg_utf8]
     */
    private fun sendRecordsResult(recordType: Byte, success: Boolean, message: String?) {
        if (!connected.get()) return
        try {
            val msgBytes = (message ?: "").toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(1 + 1 + 1 + 2 + msgBytes.size)
            payload[0] = MSG_RECORDS_RESULT
            payload[1] = recordType
            payload[2] = (if (success) 1 else 0).toByte()
            payload[3] = (msgBytes.size and 0xFF).toByte()
            payload[4] = ((msgBytes.size shr 8) and 0xFF).toByte()
            System.arraycopy(msgBytes, 0, payload, 5, msgBytes.size)
            sendFrame(payload)
        } catch (e: IOException) {
            Log.e(TAG, "发送记录结果失败", e)
        }
    }

    // ======================== 协议帧编解码 ========================

    /**
     * 读取一帧：先读 4 字节长度（小端序），再读对应字节的 payload。
     *
     * @return payload 字节数组，或 {@code null} 如果连接断开
     */
    @Throws(IOException::class)
    private fun readFrame(): ByteArray? {
        // 读取 4 字节长度（C# 端 BitConverter 是小端序）
        val lenBuf = ByteArray(4)
        if (!readExact(lenBuf, 4))
            return null

        // 小端序解析
        val length = (lenBuf[0].toInt() and 0xFF) or
            ((lenBuf[1].toInt() and 0xFF) shl 8) or
            ((lenBuf[2].toInt() and 0xFF) shl 16) or
            ((lenBuf[3].toInt() and 0xFF) shl 24)

        if (length <= 0 || length > 100 * 1024 * 1024) {
            notifyLog("无效帧长度: " + length)
            return null
        }

        val payload = ByteArray(length)
        if (!readExact(payload, length))
            return null
        return payload
    }

    /**
     * 精确读取指定字节数。
     *
     * @param buffer 目标缓冲区
     * @param count  要读取的字节数
     * @return {@code true} 读取成功，{@code false} 连接断开
     */
    @Throws(IOException::class)
    private fun readExact(buffer: ByteArray, count: Int): Boolean {
        val inp = input ?: return false
        var offset = 0
        while (offset < count) {
            val read = inp.read(buffer, offset, count - offset)
            if (read == -1) return false
            offset += read
        }
        return true
    }

    /**
     * 发送一帧：写入 [4字节长度(小端)][payload]。
     */
    @Throws(IOException::class)
    private fun sendFrame(payload: ByteArray) {
        val out = output ?: return
        // C# 端用 BitConverter.GetBytes(int) 读取，是小端序
        // Java 端需要写入小端序的长度
        val length = payload.size
        out.writeByte(length and 0xFF)
        out.writeByte((length shr 8) and 0xFF)
        out.writeByte((length shr 16) and 0xFF)
        out.writeByte((length shr 24) and 0xFF)
        out.write(payload)
        out.flush()
    }

    /**
     * 发送 HELLO 消息: [type][2 bytes name_len][name_utf8]
     */
    @Throws(IOException::class)
    private fun sendHello(clientName: String) {
        val nameBytes = clientName.toByteArray(StandardCharsets.UTF_8)
        val payload = ByteArray(1 + 2 + nameBytes.size)
        payload[0] = MSG_HELLO
        payload[1] = (nameBytes.size and 0xFF).toByte()
        payload[2] = ((nameBytes.size shr 8) and 0xFF).toByte()
        System.arraycopy(nameBytes, 0, payload, 3, nameBytes.size)
        sendFrame(payload)
    }

    /**
     * 发送 SYNC_RESULT 消息: [type][1 byte success][2 bytes msg_len][msg_utf8]
     */
    private fun sendSyncResult(success: Boolean, message: String?) {
        if (!connected.get()) return
        try {
            val msgBytes = (message ?: "").toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(1 + 1 + 2 + msgBytes.size)
            payload[0] = MSG_SYNC_RESULT
            payload[1] = (if (success) 1 else 0).toByte()
            payload[2] = (msgBytes.size and 0xFF).toByte()
            payload[3] = ((msgBytes.size shr 8) and 0xFF).toByte()
            System.arraycopy(msgBytes, 0, payload, 4, msgBytes.size)
            sendFrame(payload)
        } catch (e: IOException) {
            Log.e(TAG, "发送同步结果失败", e)
        }
    }

    /**
     * 发送 PONG 消息。
     */
    @Throws(IOException::class)
    private fun sendPong() {
        sendFrame(byteArrayOf(MSG_PONG))
    }

    // ======================== 工具方法 ========================

    /**
     * 关闭 Socket 和流。
     */
    private fun closeSocket() {
        try { input?.close() } catch (ignored: Exception) {}
        try { output?.close() } catch (ignored: Exception) {}
        val s = socket
        try { if (s != null && !s.isClosed) s.close() } catch (ignored: Exception) {}
    }

    // ======================== 主线程回调 ========================

    /**
     * 通知已连接。
     *
     * @param name 名称
     */
    private fun notifyConnected(name: String) {
        mainHandler.post { callback.onConnected(name) }
    }

    /**
     * 通知已断开。
     *
     * @param reason 原因
     */
    private fun notifyDisconnected(reason: String) {
        mainHandler.post { callback.onDisconnected(reason) }
    }

    /**
     * 通知数据synced。
     *
     * @param fileName 文件名称 参数
     * @param success success 参数
     * @param message 消息
     */
    private fun notifyDataSynced(fileName: String, success: Boolean, message: String) {
        mainHandler.post { callback.onDataSynced(fileName, success, message) }
    }

    /**
     * 追加运行日志（切主线程回调 UI）。
     *
     * @param message 消息
     */
    private fun notifyLog(message: String) {
        Log.d(TAG, message)
        mainHandler.post { callback.onLog(message) }
    }

    companion object {
        private const val TAG = "TcpSyncClient"

        // ======================== 消息类型常量 ========================

        private const val MSG_HELLO: Byte = 0x01
        private const val MSG_WELCOME: Byte = 0x02
        private const val MSG_SYNC_DATA: Byte = 0x03
        private const val MSG_SYNC_RESULT: Byte = 0x04
        private const val MSG_PING: Byte = 0x05
        private const val MSG_PONG: Byte = 0x06
        private const val MSG_DISCONNECT: Byte = 0x07
        /** 服务端→客户端：请求记录数据（打卡/行程） */
        private const val MSG_REQUEST_RECORDS: Byte = 0x08
        /** 客户端→服务端：记录数据（UTF-8 JSON） */
        private const val MSG_RECORDS_DATA: Byte = 0x09
        /** 服务端→客户端：推送记录数据（UTF-8 JSON） */
        private const val MSG_PUSH_RECORDS: Byte = 0x0A
        /** 客户端→服务端：记录推送/合并结果 */
        private const val MSG_RECORDS_RESULT: Byte = 0x0B

        // ---- 记录类型 ----
        /** 站点打卡记录 */
        private const val RECORD_TYPE_CHECKIN: Byte = 1
    }
}
