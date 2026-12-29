package com.rabbitc.subway.network

import android.content.Context
import com.rabbitc.subway.jd.JdSync
import com.rabbitc.subway.utils.CheckInManager
import com.rabbitc.subway.utils.TripHistoryManager

/**
 * 记录类型到具体仓库的映射 —— 服务端和客户端都走这里，避免两边各写一套 switch 走偏。
 *
 * <p>五类记录：打卡、行程、投递记录、求职配置、简历主稿。前两类是 MetroAndroid 原有的，
 * 后三类来自求职助手（见 {@link JdSync}）。</p>
 */
class SyncRecordCodec private constructor() {

    /** 一次导出/合并的结果。 */
    class Result(@JvmField val ok: Boolean, @JvmField val message: String) {

        companion object {
            /**
             * fail。
             *
             * @param message 消息
             * @return Result 实例
             */
            @JvmStatic
            fun fail(message: String): Result {
                return Result(false, message)
            }
        }
    }

    companion object {

        /** 记录类型的中文名，日志与结果提示都用它。 */
        @JvmStatic
        fun name(recordType: Byte): String {
            return when (recordType) {
                SyncProtocol.RECORD_CHECKIN -> "打卡记录"
                SyncProtocol.RECORD_TRIP -> "行程记录"
                SyncProtocol.RECORD_JD_RECORDS -> "投递记录"
                SyncProtocol.RECORD_JD_CONFIG -> "求职配置"
                SyncProtocol.RECORD_JD_RESUME -> "简历主稿"
                else -> "未知记录(" + recordType + ")"
            }
        }

        /** 导出本机某一类记录为 JSON 文本；未知类型返回空串。 */
        @JvmStatic
        fun export(context: Context, recordType: Byte): String {
            return when (recordType) {
                SyncProtocol.RECORD_CHECKIN -> CheckInManager(context).exportAsJson()
                SyncProtocol.RECORD_TRIP -> TripHistoryManager(context).exportAsJson()
                SyncProtocol.RECORD_JD_RECORDS -> JdSync.exportRecords(context)
                SyncProtocol.RECORD_JD_CONFIG -> JdSync.exportConfig(context)
                SyncProtocol.RECORD_JD_RESUME -> JdSync.exportResume(context)
                else -> ""
            }
        }

        /** 把对端的 JSON 合并进本机；合并口径见各类仓库自己的说明。 */
        @JvmStatic
        fun merge(context: Context, recordType: Byte, json: String): Result {
            return when (recordType) {
                SyncProtocol.RECORD_CHECKIN -> {
                    val added = CheckInManager(context).mergeFromJson(json)
                    if (added < 0) {
                        Result.fail("打卡记录 JSON 解析失败")
                    } else {
                        Result(true, "打卡记录合并完成，新增 " + added + " 条")
                    }
                }
                SyncProtocol.RECORD_TRIP -> {
                    val added = TripHistoryManager(context).mergeFromJson(json)
                    if (added < 0) {
                        Result.fail("行程记录 JSON 解析失败")
                    } else {
                        Result(true, "行程记录合并完成，新增 " + added + " 条")
                    }
                }
                SyncProtocol.RECORD_JD_RECORDS -> {
                    val outcome = JdSync.mergeRecords(context, json)
                    Result(outcome.ok, outcome.message)
                }
                SyncProtocol.RECORD_JD_CONFIG -> {
                    val outcome = JdSync.mergeConfig(context, json)
                    Result(outcome.ok, outcome.message)
                }
                SyncProtocol.RECORD_JD_RESUME -> {
                    val outcome = JdSync.mergeResume(context, json)
                    Result(outcome.ok, outcome.message)
                }
                else -> Result.fail("不认识的记录类型：" + recordType)
            }
        }
    }
}
