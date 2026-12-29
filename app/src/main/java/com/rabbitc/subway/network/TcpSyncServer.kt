package com.rabbitc.subway.network

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手机端同步服务端 —— 让另一台手机（或电脑端）连过来，双向合并记录。
 *
 * <p>协议与 {@link TcpSyncClient} 完全一致，见 {@link SyncProtocol}。
 * 两端角色对称：一端开监听当接收端，另一端用 TcpSyncClient 连过去。</p>
 *
 * <p>连接建立后的动作（两个方向一次做完）：</p>
 * <ol>
 *   <li>推送本机的打卡、行程、投递记录、求职配置、简历主稿给对方，对方合并入库</li>
 *   <li>反向请求同样这五类记录，本机合并入库</li>
 * </ol>
 *
 * <p>合并口径各不相同（打卡按站点+时间戳、投递记录按 id + 更新时间、配置逐字段补缺），
 * 见 {@code CheckInManager.mergeFromJson} 与 {@code JdSync}。所以两边都开过、
 * 来回同步几次也不会出现重复记录或被旧数据盖掉新改动。</p>
 */
class TcpSyncServer(context: Context, private val callback: Callback?) {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var peerSocket: Socket? = null
    private var acceptThread: Thread? = null

    /** 回调都在主线程。 */
    interface Callback {
        /**
         * 监听启动成功。
         *
         * @param port 实际绑定的端口
         */
        fun onStarted(port: Int)

        /**
         * 错误回调：记录原因并向用户提示。
         *
         * @param message 消息
         */
        fun onError(message: String)

        /**
         * 对端连接建立回调。
         *
         * @param peerName 对端名称 参数
         * @param peerIp 对端ip 参数
         */
        fun onPeerConnected(peerName: String, peerIp: String)

        /**
         * 对端连接断开回调。
         *
         * @param reason 原因
         */
        fun onPeerDisconnected(reason: String)

        /**
         * 日志回调：追加一条运行日志。
         *
         * @param message 消息
         */
        fun onLog(message: String)
    }

    // ======================== 对外 API ========================

    /**
     * 开始监听。已在监听时重复调用无效果。
     *
     * @param port 端口，传 0 或非法值用 {@link SyncProtocol#DEFAULT_PORT}
     * @return false 表示端口被占用或权限不足
     */
    fun start(port: Int): Boolean {
        if (running.get()) return true
        val usePort = if (port > 0 && port < 65536) port else SyncProtocol.DEFAULT_PORT
        try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(usePort))
            serverSocket = socket
        } catch (e: IOException) {
            Log.e(TAG, "监听失败", e)
            notifyError("端口 " + usePort + " 被占用")
            return false
        }

        running.set(true)
        val thread = Thread({ acceptLoop(usePort) }, "sync-accept")
        acceptThread = thread
        thread.start()
        notifyStarted(usePort)
        return true
    }

    /** 停止监听并断开当前连接。 */
    fun stop() {
        running.set(false)
        closeQuietly(peerSocket)
        closeQuietly(serverSocket)
        peerSocket = null
        serverSocket = null
    }

    /**
     * 判断running是否成立。
     *
     * @return 是否满足条件
     */
    fun isRunning(): Boolean {
        return running.get()
    }

    /** 当前是否已有一台设备连着；同一时刻只服务一个对端。 */
    fun hasPeer(): Boolean {
        val socket = peerSocket
        return socket != null && socket.isConnected && !socket.isClosed
    }

    // ======================== 监听与握手 ========================

    /**
     * 监听线程主循环：接受对端连接并独占处理，断开后再回到等待状态。
     *
     * @param port 实际监听端口，仅用于日志提示
     */
    private fun acceptLoop(port: Int) {
        notifyLog("正在监听 " + port + "，等另一台设备连过来")
        while (running.get()) {
            val socket: Socket
            try {
                socket = serverSocket!!.accept()
            } catch (e: IOException) {
                if (running.get()) notifyLog("等待连接中断: " + e.message)
                break
            }
            // 同一时刻只服务一个对端：并发合并会破坏先推后拉的对称性
            if (hasPeer()) {
                notifyLog("已有设备连接，拒绝新的连接")
                closeQuietly(socket)
                continue
            }
            peerSocket = socket
            try {
                serve(socket)
            } catch (e: IOException) {
                notifyLog("连接中断: " + e.message)
            } finally {
                closeQuietly(socket)
                peerSocket = null
                notifyPeerDisconnected("连接已关闭")
            }
        }
    }

    /**
     * 完成一次同步会话：握手 → 推送本机记录 → 请求对端记录 → 收发循环。
     *
     * @param socket 已建立的连接
     * @throws IOException 连接中断或读写失败时抛出，由调用方清理资源
     */
    @Throws(IOException::class)
    private fun serve(socket: Socket) {
        // 关掉 Nagle：同步帧较小，攒包会明显拖慢握手与记录推送
        socket.tcpNoDelay = true
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())

        val peerIp = if (socket.inetAddress == null) {
            "?"
        } else {
            socket.inetAddress.hostAddress
        }

        // 先自我介绍，再等对端的 Hello
        SyncProtocol.writeFrame(output, SyncProtocol.welcome(localName()))
        var peerName = peerIp
        val first = SyncProtocol.readFrame(input)
        Log.i(TAG, "serve: first=" + (if (first == null) "null" else ("len=" + first.size + " type=" + first[0])))
        if (first == null) return
        if (first[0] == SyncProtocol.MSG_HELLO) {
            val name = SyncProtocol.readShortString(first, 1)
            if (!name.isEmpty()) peerName = name
        }
        notifyPeerConnected(peerName, peerIp)

        // 一次连接里把两个方向都做完：先推自己的，再拉对方的。
        // 每一帧都必须过 writeFrame 套上长度头 —— 之前这里直接 output.write(payload)，
        // 对端会把 payload 首字节当帧长读，第一次同步就卡死（56 MB 的假帧）。
        for (recordType in SyncProtocol.ALL_RECORD_TYPES) {
            SyncProtocol.writeFrame(
                output,
                SyncProtocol.pushRecords(recordType, SyncRecordCodec.export(appContext, recordType))
            )
        }
        for (recordType in SyncProtocol.ALL_RECORD_TYPES) {
            SyncProtocol.writeFrame(output, SyncProtocol.requestRecords(recordType))
        }
        output.flush()
        Log.i(TAG, "serve: pushes flushed")
        notifyLog("已推送本机记录，并请求对方记录")

        // 之后进入收发循环
        while (running.get()) {
            val payload = SyncProtocol.readFrame(input) ?: break
            handle(payload, output)
        }
    }

    /**
     * 按协议类型分发一帧消息：ping/pong、记录推送、同步结果与断连通知。
     *
     * @param payload 已去掉长度头的完整帧
     * @param output 用于回包的输出流
     * @throws IOException 回包写入失败时抛出
     */
    @Throws(IOException::class)
    private fun handle(payload: ByteArray, output: DataOutputStream) {
        val type = payload[0]
        when (type) {
            SyncProtocol.MSG_PING -> SyncProtocol.writeFrame(output, byteArrayOf(SyncProtocol.MSG_PONG))

            SyncProtocol.MSG_RECORDS_DATA -> {
                // [type][记录类型][4字节长度][JSON]
                if (payload.size < 6) return
                val recordType = payload[1]
                val json = SyncProtocol.readSizedString(payload, 2) ?: return
                val result = SyncRecordCodec.merge(appContext, recordType, json)
                notifyLog(result.message)
            }

            SyncProtocol.MSG_RECORDS_RESULT -> {
                // [type][记录类型][1字节成功][2字节长度][消息]
                if (payload.size < 5) return
                val message = SyncProtocol.readShortString(payload, 3)
                if (!message.isEmpty()) notifyLog("对方：" + message)
            }

            SyncProtocol.MSG_DISCONNECT -> running.set(false)

            SyncProtocol.MSG_SYNC_DATA -> {
                // 手机之间不互传地图包，收到就忽略（电脑端推地图走的是 TcpSyncClient）
                notifyLog("收到地图推送，手机互传暂不处理")
            }

            else -> notifyLog("未知消息: 0x" + Integer.toHexString(type.toInt() and 0xFF))
        }
    }

    // ======================== 本机信息 ========================

    /**
     * 取本机设备型号作为握手时广播的昵称，空值回落到 "Android"。
     *
     * @return 对端日志里显示的本机名称
     */
    private fun localName(): String {
        val model = Build.MODEL?.trim() ?: "Android"
        return if (model.isEmpty()) "Android" else model
    }

    // ======================== 回调封装 ========================

    /**
     * 通知started。
     *
     * @param port port 参数
     */
    private fun notifyStarted(port: Int) {
        mainHandler.post { callback?.onStarted(port) }
    }

    /**
     * 通知错误。
     *
     * @param message 消息
     */
    private fun notifyError(message: String) {
        mainHandler.post { callback?.onError(message) }
    }

    /**
     * 通知对端已连接。
     *
     * @param name 名称
     * @param ip ip 参数
     */
    private fun notifyPeerConnected(name: String, ip: String) {
        mainHandler.post { callback?.onPeerConnected(name, ip) }
    }

    /**
     * 通知对端已断开。
     *
     * @param reason 原因
     */
    private fun notifyPeerDisconnected(reason: String) {
        mainHandler.post { callback?.onPeerDisconnected(reason) }
    }

    /**
     * 追加运行日志（切主线程回调 UI）。
     *
     * @param message 消息
     */
    private fun notifyLog(message: String) {
        Log.i(TAG, message)
        mainHandler.post { callback?.onLog(message) }
    }

    companion object {
        private const val TAG = "TcpSyncServer"

        /** 本机在局域网里的 IPv4，取不到就返回 null。 */
        @JvmStatic
        fun localIpv4(): String? {
            try {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (address in Collections.list(ni.inetAddresses)) {
                        if (address is Inet4Address && !address.isLoopbackAddress) {
                            return address.hostAddress
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "取本机 IP 失败", e)
            }
            return null
        }

        /**
         * 关闭quietly。
         *
         * @param closeable closeable 参数
         */
        private fun closeQuietly(closeable: Closeable?) {
            if (closeable == null) return
            try {
                closeable.close()
            } catch (ignored: IOException) {
                // 关闭失败无所谓，进程退出会一起回收
            }
        }
    }
}
