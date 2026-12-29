package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 换乘类型定义模型（v3：MetroLang JSON 根级 transfer_types 数组条目）。
 *
 * <p>对应 MetroLang 的 TRANSFER_TYPE 块，为一种换乘方式给出
 * 显示名称、默认耗时与是否需要再次安检。</p>
 */
class TransferType {

    /** 类型标识（TRANSFER_TYPE 块的第一列关键字），如 "SAME" */
    @JvmField var id: String? = null

    /** 显示名称，如 "同台换乘" */
    @JvmField var name: String? = null

    /** 默认换乘耗时（秒），缺省为 0 */
    @JvmField var time: Double = 0.0

    /** 运营状态，如 "OPERATING" */
    @JvmField var status: String? = null

    /** 是否需要出站安检（出现 SECURITY_CHECK 即为 true） */
    @field:SerializedName("security_check") @JvmField var securityCheck: Boolean = false
}
