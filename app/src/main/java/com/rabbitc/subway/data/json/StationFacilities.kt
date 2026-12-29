package com.rabbitc.subway.data.json

/**
 * 站点无障碍与便民设施（JSON: {@code stations[].accessibility}）。
 *
 * <p>数据由 {@code tools/fetch_accessibility.py} 从运营方官网逐站抓取，
 * 一条记录对应官网的一句位置描述。目前收录：</p>
 * <ul>
 *   <li>北京（bjsubway.com）：卫生间 / 无障碍卫生间 / 母婴室 / 直梯 /
 *       坡道 / 盲道 / 升降平台 / 爬楼车 / 招援设备</li>
 *   <li>上海（m.shmetro.com）：逐线卫生间（分费区内/外）、无障碍卫生间、
 *       无障碍电梯（含自助/非自助）</li>
 *   <li>深圳（szmc.net）：无障碍卫生间 / 第三卫生间 / 盲道 / 无障碍电梯位置</li>
 * </ul>
 *
 * <p>广州、合肥官网没有逐站设施数据，站点上不会有这个字段，
 * 界面显示暂无收录而不是编一句卫生间。</p>
 */
class StationFacilities {

    /** 数据来源说明（如北京地铁官网） */
    @JvmField var source: String? = null

    /** 抓取日期 yyyy-MM-dd */
    @JvmField var updated: String? = null

    /** 卫生间：kind = normal / accessible / third */
    @JvmField var toilets: List<StationFacilityItem>? = null

    /** 母婴室 */
    @JvmField var nursing: List<StationFacilityItem>? = null

    /** 垂直电梯（含无障碍电梯） */
    @JvmField var elevators: List<StationFacilityItem>? = null

    /** 坡道 */
    @JvmField var ramps: List<StationFacilityItem>? = null

    /** 招援 / 求助按钮 */
    @JvmField var helpPoints: List<StationFacilityItem>? = null

    /** 其他设施：升降平台、爬楼车等 */
    @JvmField var extras: List<StationFacilityItem>? = null

    /** 盲道：available / partial / none */
    @JvmField var tactilePaving: String? = null

    /** 是否完全没有可用条目（避免 UI 拿到空对象当有数据渲染） */
    fun isEmpty(): Boolean {
        return toilets?.isEmpty() != false
                && nursing?.isEmpty() != false
                && elevators?.isEmpty() != false
                && ramps?.isEmpty() != false
                && helpPoints?.isEmpty() != false
                && extras?.isEmpty() != false
                && tactilePaving?.isEmpty() != false
    }
}
