package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.RouteSegmentAdapter
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.algorithm.TimeCalculator
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.TripHistory
import com.rabbitc.subway.utils.AmapGeo
import com.rabbitc.subway.utils.CoordinateUtils
import com.rabbitc.subway.utils.LocationHelper
import com.rabbitc.subway.utils.TripHistoryManager
import com.rabbitc.subway.utils.WidgetUtils
import java.util.ArrayList
import java.util.Locale

/**
 * 单次通勤距离计算页面。
 *
 * <p>把家庭位置和公司地址转换为最近地铁站后，计算地铁距离、耗时、
 * 换乘次数及票价。</p>
 */
class CommuteDistanceActivity : AppCompatActivity() {

    private lateinit var companyAddressInput: EditText
    private lateinit var tvResult: TextView
    private lateinit var commuteRouteList: ListView
    private lateinit var tvCommuteDistance: TextView
    private lateinit var tvCommuteTime: TextView
    private lateinit var tvCommuteTransfers: TextView
    private lateinit var tvCommuteFare: TextView

    /** 住处配置来自设置页（commute_settings）：最近地铁站 + 步行距离，页面里只读。 */
    private var homeStation = ""
    private var homeWalkingMeters = 0.0
    private var homeLon = Double.NaN
    private var homeLat = Double.NaN

    /** 初始化地址、定位、计算按钮和结果列表。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_commute_distance)

        val btnBack: Button = findViewById(R.id.btnBack)
        btnBack.setOnClickListener { finish() }

        companyAddressInput = findViewById(R.id.companyAddressInput)
        tvResult = findViewById(R.id.tvResult)
        commuteRouteList = findViewById(R.id.commuteRouteList)
        tvCommuteDistance = findViewById(R.id.tvCommuteDistance)
        tvCommuteTime = findViewById(R.id.tvCommuteTime)
        tvCommuteTransfers = findViewById(R.id.tvCommuteTransfers)
        tvCommuteFare = findViewById(R.id.tvCommuteFare)

        val btnCalculate: Button = findViewById(R.id.btnCalculate)
        btnCalculate.setOnClickListener { calculate() }

        findViewById<View>(R.id.btnBatchCalc).setOnClickListener {
            startActivity(Intent(this, CommuteActivity::class.java))
        }

        loadHomeFromPrefs()
    }

    // ==================== 住处配置（设置页写入，这里只读） ====================

    /**
     * 返回住处配置的 SharedPreferences。
     *
     * @return SharedPreferences 实例
     */
    private fun homePrefs(): SharedPreferences {
        return getSharedPreferences("commute_settings", MODE_PRIVATE)
    }

    /**
     * 从偏好设置加载住处。
     */
    private fun loadHomeFromPrefs() {
        val p = homePrefs()
        homeStation = p.getString("home_station", "").orEmpty().trim()
        try {
            homeWalkingMeters = p.getString("home_distance", "").orEmpty().trim().toDouble()
        } catch (e: NumberFormatException) {
            homeWalkingMeters = 0.0
        }
        try {
            homeLon = p.getString("home_lon", "").orEmpty().trim().toDouble()
            homeLat = p.getString("home_lat", "").orEmpty().trim().toDouble()
        } catch (e: NumberFormatException) {
            homeLon = Double.NaN
            homeLat = Double.NaN
        }
    }

    /**
     * 保存companyaddress。
     */
    private fun saveCompanyAddress() {
        homePrefs().edit()
            .putString("company_address", companyAddressInput.text.toString().trim())
            .apply()
    }

    /** 校验输入、调用地理编码服务并异步计算通勤路线。 */
    @SuppressLint("SetTextI18n")
    private fun calculate() {
        val companyAddress = companyAddressInput.text.toString().trim()

        if (TextUtils.isEmpty(homeStation)) {
            Toast.makeText(this, "请先在设置页配置住处位置，填最近地铁站和步行距离", Toast.LENGTH_LONG).show()
            return
        }
        if (TextUtils.isEmpty(companyAddress)) {
            Toast.makeText(this, "请输入公司详细地址", Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = getSharedPreferences("amap_settings", MODE_PRIVATE)
        val apiKey = prefs.getString("amap_api_key", "").orEmpty().trim()
        if (TextUtils.isEmpty(apiKey)) {
            // 家这一侧没有 Key 也能用（手填站名 + 步行距离），但公司地址必须地理编码
            Toast.makeText(
                this,
                "未设置高德 API Key，无法解析公司地址；可在设置页填 Key",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        tvResult.text = "正在解析公司地址..."
        saveCompanyAddress()                // 公司地址记下来，下次免重填
        val finalApiKey = apiKey
        val finalHomeStation = homeStation
        val finalHomeLon = homeLon
        val finalHomeLat = homeLat
        val finalHomeWalking = homeWalkingMeters
        val walkSpeed = AmapGeo.walkSpeed(homePrefs())

        Thread {
            val companyCoord: DoubleArray? = AmapGeo.resolveAddress(
                companyAddress,
                DataCache.getInstance().keyCity,
                finalApiKey
            )
            if (companyCoord == null) {
                runOnUiThread { tvResult.text = "公司地址解析失败" }
                return@Thread
            }

            var homeNearest: LocationHelper.NearbyStation?
            if (!TextUtils.isEmpty(finalHomeStation)) {
                val coords = DataCache.getInstance().stationCoords
                val stationCoord = if (coords != null) coords[finalHomeStation] else null
                if (stationCoord == null) {
                    runOnUiThread { tvResult.text = "找不到家附近站点：" + finalHomeStation }
                    return@Thread
                }
                homeNearest = LocationHelper.NearbyStation(finalHomeStation, finalHomeWalking)
            } else {
                homeNearest = LocationHelper.findNearestStationGcj(finalHomeLon, finalHomeLat)
            }

            val companyNearest = LocationHelper.findNearestStationGcj(companyCoord[0], companyCoord[1])
            if (homeNearest == null || companyNearest == null) {
                runOnUiThread { tvResult.text = "未找到附近地铁站" }
                return@Thread
            }

            val homeName = homeNearest.name ?: ""
            val companyName = companyNearest.name ?: ""
            val coords = DataCache.getInstance().stationCoords
            val homeCoord = if (coords != null) coords[homeName] else null
            val companyStationCoord = if (coords != null) coords[companyName] else null
            val stationDistance = if (homeCoord != null && companyStationCoord != null)
                CoordinateUtils.haversineDistance(
                    homeCoord[0], homeCoord[1],
                    companyStationCoord[0], companyStationCoord[1]
                )
            else
                0.0

            val result: String
            if (homeName == companyName || stationDistance <= 0) {
                runOnUiThread {
                    tvCommuteDistance.text = "0千米"
                    tvCommuteTime.text = "0分钟"
                    tvCommuteTransfers.text = "0次换乘"
                    tvCommuteFare.text = "0元"
                }
                result = "" + homeName + "→" + companyName +
                    "\n无需乘坐地铁，请参考步行方案"
                val sameStation = TripHistory(homeName, companyName, System.currentTimeMillis())
                sameStation.city = DataCache.getInstance().keyCity
                sameStation.distanceKm = 0.0
                sameStation.transfers = 0
                sameStation.fare = 0.0
                sameStation.timeMinutes = 0.0
                sameStation.mode = "通勤查询"
                sameStation.stations = ArrayList()
                sameStation.pathNodes = ArrayList()
                sameStation.segments = ArrayList()
                runOnUiThread { commuteRouteList.adapter = null }
                TripHistoryManager(this@CommuteDistanceActivity).addRecord(sameStation)
            } else {
                val cache = DataCache.getInstance()
                val graph = MetroGraph()
                graph.buildGraphs(cache.metroData!!, cache.keyCity)
                val weight = SearchWeight(0.0, 0.0, 1000.0, 1.0, 0.0)
                val path = graph.findTransferPath(homeName, companyName, weight)
                if (path.transfers == -1) {
                    result = "两个地铁站之间未找到可用地铁线路"
                    runOnUiThread { commuteRouteList.adapter = null }
                } else {
                    val pathNodes = path.path ?: emptyList()
                    val segments = graph.getRouteSegments(pathNodes)
                    val metroDistance = graph.computePathDistance(pathNodes)
                    val timeMinutes =
                        TimeCalculator.computeTotalTime(pathNodes, graph, weight, System.currentTimeMillis()) / 60.0
                    val stationCount = graph.getUniqueStationCount(pathNodes) - 1

                    result = "" + homeName + " 步行 " +
                        CoordinateUtils.formatDistance(homeNearest.distanceMeters) +
                        "，约 " + AmapGeo.walkMinutes(homeNearest.distanceMeters, walkSpeed) + " 分钟" +
                        "→" + companyName + " 步行 " +
                        CoordinateUtils.formatDistance(companyNearest.distanceMeters) +
                        "，约 " + AmapGeo.walkMinutes(companyNearest.distanceMeters, walkSpeed) + " 分钟"
                    val finalSegments = segments
                    runOnUiThread {
                        commuteRouteList.adapter = RouteSegmentAdapter(this@CommuteDistanceActivity, finalSegments)
                        tvCommuteDistance.text = String.format(Locale.US, "%.1f千米", metroDistance)
                        tvCommuteTime.text = String.format(Locale.US, "%.1f分钟", timeMinutes)
                        tvCommuteTransfers.text = path.transfers.toString() + "次换乘"
                        tvCommuteFare.text = String.format(Locale.US, "%.0f元", path.totalMoney)
                        WidgetUtils.setListViewHeightBasedOnChildren(commuteRouteList)
                    }

                    val record = TripHistory(homeName, companyName, System.currentTimeMillis())
                    record.city = cache.keyCity
                    record.distanceKm = metroDistance
                    record.transfers = path.transfers
                    record.fare = path.totalMoney
                    record.timeMinutes = timeMinutes
                    record.specialMoney = path.specialMoney
                    record.stationCount = stationCount
                    record.mode = "通勤查询"
                    record.stations = ArrayList()
                    for (node in pathNodes) {
                        val parts = node.split("\\|".toRegex())
                        if (parts.size >= 2) record.stations.add(parts[1])
                    }
                    record.pathNodes = ArrayList(pathNodes)
                    record.segments = ArrayList(segments)
                    TripHistoryManager(this@CommuteDistanceActivity).addRecord(record)
                }
            }

            val finalResult = result
            runOnUiThread { tvResult.text = finalResult }
        }.start()
    }
}
