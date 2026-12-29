package com.rabbitc.subway.data.json

/** 线路运营公司元数据。 */
class OperatorCompany {
    @JvmField var Id: String? = null
    @JvmField var Name: String? = null
    @JvmField var ShortName: String? = null
    @JvmField var EnName: String? = null
    @JvmField var Country: String? = null
    @JvmField var City: String? = null
    @JvmField var Founded: Int? = null
    @JvmField var Website: String? = null
    @JvmField var Hotline: String? = null
    @JvmField var Description: String? = null
    @JvmField var LogoBase64: String? = null
    @JvmField var Lines: List<String>? = null
}
