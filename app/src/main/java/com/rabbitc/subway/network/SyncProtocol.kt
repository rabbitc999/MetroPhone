package com.rabbitc.subway.network

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * 设备同步的二进制协议（与 MetroEditor 的 TcpSyncServer.cs 一致，全部小端序）。
 *
 * <p>帧格式：{@code [4 bytes payload_length][payload]}，payload 首字节为消息类型：</p>
 * <pre>
 * 0x01 Hello          客户端→服务端  [类型][2字节设备名长度][设备名]
 * 0x02 Welcome        服务端→客户端  [类型][2字节服务端名长度][服务端名]
 * 0x03 SyncData       服务端→客户端  [类型][2字节文件名长度][文件名][4字节数据长度][数据]
 * 0x04 SyncResult     客户端→服务端  [类型][1字节成功][2字节消息长度][消息]
 * 0x05/0x06 Ping/Pong 双向
 * 0x07 Disconnect     双向
 * 0x08 RequestRecords 请求方→持有方  [类型][1字节记录类型]
 * 0x09 RecordsData    持有方→请求方  [类型][1字节记录类型][4字节 JSON 长度][JSON]
 * 0x0A PushRecords    推送方→接收方  [类型][1字节记录类型][4字节 JSON 长度][JSON]
 * 0x0B RecordsResult  接收方→推送方  [类型][1字节记录类型][1字节成功][2字节消息长度][消息]
 * </pre>
 *
 * <p>记录类型：1 = 站点打卡，2 = 历史行程，3 = 投递记录，4 = 求职配置，5 = 简历主稿。</p>
 *
 * <p>手机与手机互传时两边角色是对称的：一端开监听当接收端，
 * 另一端用 {@link TcpSyncClient} 连过去，协议帧完全一样。</p>
 */
class SyncProtocol private constructor() {

    companion object {

        // ======================== 消息类型 ========================
        const val MSG_HELLO: Byte = 0x01
        const val MSG_WELCOME: Byte = 0x02
        const val MSG_SYNC_DATA: Byte = 0x03
        const val MSG_SYNC_RESULT: Byte = 0x04
        const val MSG_PING: Byte = 0x05
        const val MSG_PONG: Byte = 0x06
        const val MSG_DISCONNECT: Byte = 0x07
        const val MSG_REQUEST_RECORDS: Byte = 0x08
        const val MSG_RECORDS_DATA: Byte = 0x09
        const val MSG_PUSH_RECORDS: Byte = 0x0A
        const val MSG_RECORDS_RESULT: Byte = 0x0B

        // ======================== 记录类型 ========================
        const val RECORD_CHECKIN: Byte = 1
        const val RECORD_TRIP: Byte = 2
        /** 求职助手的投递记录（JdRecord 全量）。 */
        const val RECORD_JD_RECORDS: Byte = 3
        /** 求职助手配置：个人信息 / AI 端点 / 评分口径 / 解析规则 / 招呼语模板。 */
        const val RECORD_JD_CONFIG: Byte = 4
        /** 简历主稿（resume_main.md）。 */
        const val RECORD_JD_RESUME: Byte = 5

        /** 一次连接里要互换的全部记录类型，顺序即收发顺序。 */
        @JvmField
        val ALL_RECORD_TYPES: ByteArray = byteArrayOf(
            RECORD_CHECKIN, RECORD_TRIP, RECORD_JD_RECORDS, RECORD_JD_CONFIG, RECORD_JD_RESUME
        )

        /** 默认监听端口，与电脑端、手动连接对话框的默认值保持一致。 */
        const val DEFAULT_PORT = 28080

        /** 单帧上限，防止对端发个畸形长度把内存吃光。 */
        private const val MAX_FRAME = 100 * 1024 * 1024

        // ======================== 帧编解码 ========================

        /** 读一帧，返回 payload（含类型字节）；连接断开返回 null。 */
        @JvmStatic
        @Throws(IOException::class)
        fun readFrame(inputStream: DataInputStream): ByteArray? {
            val len = ByteArray(4)
            if (!readExact(inputStream, len, 4)) return null
            val length = (len[0].toInt() and 0xFF) or
                ((len[1].toInt() and 0xFF) shl 8) or
                ((len[2].toInt() and 0xFF) shl 16) or
                ((len[3].toInt() and 0xFF) shl 24)
            if (length <= 0 || length > MAX_FRAME) return null
            val payload = ByteArray(length)
            if (!readExact(inputStream, payload, length)) return null
            return payload
        }

        /**
         * 读取exact。
         *
         * @param inputStream 在 参数
         * @param buffer buffer 参数
         * @param count 统计 参数
         * @return 是否满足条件
         */
        @Throws(IOException::class)
        private fun readExact(inputStream: InputStream, buffer: ByteArray, count: Int): Boolean {
            var offset = 0
            while (offset < count) {
                val read = inputStream.read(buffer, offset, count - offset)
                if (read == -1) return false
                offset += read
            }
            return true
        }

        /** 写一帧。 */
        @JvmStatic
        @Throws(IOException::class)
        fun writeFrame(out: DataOutputStream, payload: ByteArray) {
            val length = payload.size
            out.writeByte(length and 0xFF)
            out.writeByte((length shr 8) and 0xFF)
            out.writeByte((length shr 16) and 0xFF)
            out.writeByte((length shr 24) and 0xFF)
            out.write(payload)
            out.flush()
        }

        // ======================== 组包 ========================

        /** [0x02][2字节名字长度][名字] */
        @JvmStatic
        fun welcome(name: String): ByteArray {
            val bytes = name.toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(1 + 2 + bytes.size)
            payload[0] = MSG_WELCOME
            putShort(payload, 1, bytes.size)
            System.arraycopy(bytes, 0, payload, 3, bytes.size)
            return payload
        }

        /** [0x08][记录类型] */
        @JvmStatic
        fun requestRecords(recordType: Byte): ByteArray {
            return byteArrayOf(MSG_REQUEST_RECORDS, recordType)
        }

        /** [0x0A][记录类型][4字节长度][JSON] */
        @JvmStatic
        fun pushRecords(recordType: Byte, json: String): ByteArray {
            val bytes = json.toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(1 + 1 + 4 + bytes.size)
            payload[0] = MSG_PUSH_RECORDS
            payload[1] = recordType
            putInt(payload, 2, bytes.size)
            System.arraycopy(bytes, 0, payload, 6, bytes.size)
            return payload
        }

        // ======================== 读字段 ========================

        /**
         * 读取shortstring。
         *
         * @param body body 参数
         * @param offset offset 参数
         * @return 结果字符串
         */
        @JvmStatic
        fun readShortString(body: ByteArray?, offset: Int): String {
            if (body == null || body.size < offset + 2) return ""
            val len = (body[offset].toInt() and 0xFF) or ((body[offset + 1].toInt() and 0xFF) shl 8)
            val start = offset + 2
            if (len <= 0 || body.size < start + len) return ""
            return String(body, start, len, StandardCharsets.UTF_8)
        }

        /** 从 offset 读 4 字节小端 int，越界返回 -1。 */
        @JvmStatic
        fun readInt(body: ByteArray?, offset: Int): Int {
            if (body == null || body.size < offset + 4) return -1
            return (body[offset].toInt() and 0xFF) or
                ((body[offset + 1].toInt() and 0xFF) shl 8) or
                ((body[offset + 2].toInt() and 0xFF) shl 16) or
                ((body[offset + 3].toInt() and 0xFF) shl 24)
        }

        /** 从 offset 读4字节长度 + UTF-8，用于 RECORDS_DATA / PUSH_RECORDS。 */
        @JvmStatic
        fun readSizedString(body: ByteArray?, offset: Int): String? {
            val len = readInt(body, offset)
            val start = offset + 4
            if (len < 0 || body!!.size < start + len) return null
            return String(body, start, len, StandardCharsets.UTF_8)
        }

        /**
         * 写入short。
         *
         * @param target 目标
         * @param offset offset 参数
         * @param value 值
         */
        private fun putShort(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value and 0xFF).toByte()
            target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }

        /**
         * 写入int。
         *
         * @param target 目标
         * @param offset offset 参数
         * @param value 值
         */
        private fun putInt(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value and 0xFF).toByte()
            target[offset + 1] = ((value shr 8) and 0xFF).toByte()
            target[offset + 2] = ((value shr 16) and 0xFF).toByte()
            target[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }
    }
}
