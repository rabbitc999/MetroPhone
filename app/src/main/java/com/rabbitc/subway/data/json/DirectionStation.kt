package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 方向上的站点数据，表示线路中某个运行方向上一个车站的信息。
 * 包含站点名称、到下一站的距离和停站时间等运行参数。
 */
class DirectionStation {

    /** 站点名称 */
    @JvmField var name: String? = null

    /** 到下一站的距离（米），终点站该值为 null */
    @JvmField var next: Double? = null

    /** 该站停站时间（秒）（JSON: "dwell_time"） */
    @field:SerializedName("dwell_time") @JvmField var dwellTime: Double? = null

    /** 从本站出发到下一站的实测行车秒数。 */
    @field:SerializedName("run_time_seconds") @JvmField var runTimeSeconds: Double? = null

    /**
     * 站点状态（JSON: "status"，可选）。
     * <p>"pending" = 在建站：线路已铺轨、列车过站不停，该站不参与建图
     * （首都机场线望京南站）；缺省为正常运营站。</p>
     */
    @JvmField var status: String? = null
}
