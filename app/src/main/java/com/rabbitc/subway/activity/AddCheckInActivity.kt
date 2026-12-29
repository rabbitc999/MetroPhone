package com.rabbitc.subway.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.annotation.Nullable
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.utils.LocationHelper
import java.util.ArrayList
import java.util.Locale
import java.util.TreeSet

/**
 * 新增站点打卡入口：定位并展示附近站点，或手动输入站名，随后进入打卡表单。
 *
 * <p>打卡表单、图片、日期与备注的填写在 {@link CheckInFormActivity} 中完成。</p>
 */
class AddCheckInActivity : AppCompatActivity() {
    private lateinit var tvLocationStatus: TextView
    private lateinit var tvNearbyTitle: TextView
    private lateinit var nearbyStationContainer: LinearLayout
    private lateinit var manualStationInput: AutoCompleteTextView

    private var currentLon: Double = Double.NaN
    private var currentLat: Double = Double.NaN

    /**
     * Activity/组件生命周期回调：创建时初始化视图、数据绑定与监听器。
     */
    override fun onCreate(@Nullable savedInstanceState: Bundle?) {
        // 入口可能来自附近站点跳转或普通新增页面。
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_check_in)

        initViews()

        val stationName = getIntent().getStringExtra(EXTRA_STATION_NAME)
        if (!TextUtils.isEmpty(stationName)) {
            startCheckInForm(stationName)
            return
        }

        if (LocationHelper.hasLocationPermission(this)) {
            startLocate()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQUEST_LOCATION_PERMISSION
            )
        }

        // 设计稿 10 当前定位卡的手动输入入口：跳过定位卡片，直接滚到手动补卡区。
        if (getIntent().getBooleanExtra(EXTRA_FOCUS_MANUAL, false)) {
            val manualCard: View? = findViewById(R.id.manualCard)
            val scroll: ScrollView? = findViewById(R.id.addCheckInScroll)
            if (manualCard != null && scroll != null) {
                scroll.post { scroll.smoothScrollTo(0, manualCard.top) }
            }
        }
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        // 只在这里绑定布局控件，业务方法通过成员变量更新状态，避免重复查找视图。
        val btnBack: Button = findViewById(R.id.btnBack)
        tvLocationStatus = findViewById(R.id.tvLocationStatus)
        tvNearbyTitle = findViewById(R.id.tvNearbyTitle)
        nearbyStationContainer = findViewById(R.id.nearbyStationContainer)
        manualStationInput = findViewById(R.id.manualStationInput)
        val btnManualCheckIn: Button = findViewById(R.id.btnManualCheckIn)

        btnBack.setOnClickListener { finish() }
        setupManualInput()

        btnManualCheckIn.text = "手动补卡"
        btnManualCheckIn.setOnClickListener {
            val name = manualStationInput.text.toString().trim()
            if (TextUtils.isEmpty(name)) {
                Toast.makeText(this, "请输入站点名称", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startCheckInForm(name)
        }
    }

    /**
     * 配置手动输入区域。
     */
    private fun setupManualInput() {
        // 坐标表的键名是当前地图的完整站点集合，排序后交给模糊适配器提供补全。
        val stations: MutableList<String> = ArrayList()
        val coords: Map<String, DoubleArray>? = DataCache.getInstance().stationCoords
        if (coords != null) {
            stations.addAll(TreeSet(coords.keys))
        }
        val adapter = FuzzyStationAdapter(this, stations)
        manualStationInput.setAdapter(adapter)
        manualStationInput.threshold = 1
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        @NonNull permissions: Array<out String>,
        @NonNull grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startLocate()
            } else {
                tvLocationStatus.text = "未授予定位权限，无法获取附近站点，可在系统设置中开启定位权限"
            }
        }
    }

    /**
     * 开始定位请求。
     */
    private fun startLocate() {
        // 定位回调可能来自后台线程，UI 更新统一切回主线程后再刷新附近站点。
        tvLocationStatus.text = "正在获取位置..."
        LocationHelper.getCurrentLocation(this, LocationHelper.LOCATION_TIMEOUT_MS,
            object : LocationHelper.OnLocationResult {
                /**
                 * 定位成功回调：经纬度为 WGS-84 坐标。
                 *
                 * @param longitude 经度（WGS-84）
                 * @param latitude 纬度（WGS-84）
                 */
                override fun onLocation(longitude: Double, latitude: Double) {
                    currentLon = longitude
                    currentLat = latitude
                    runOnUiThread {
                        // 卡片标题已是当前定位，这里只显示坐标值，不再重复前缀
                        tvLocationStatus.text = String.format(
                            Locale.getDefault(),
                            "%.5f, %.5f", latitude, longitude
                        )
                        refreshNearbyStations()
                    }
                }

                /**
                 * 错误回调：记录原因并向用户提示。
                 *
                 * @param reason 原因
                 */
                override fun onError(reason: String?) {
                    runOnUiThread { tvLocationStatus.text = reason }
                }
            })
    }

    /**
     * 刷新附近站点列表。
     */
    private fun refreshNearbyStations() {
        // 没有有效坐标时保留当前界面，避免把“定位失败”误显示成“附近无站点”。
        if (currentLon.isNaN() || currentLat.isNaN()) {
            return
        }

        val nearby = LocationHelper.findNearbyStations(
            currentLon, currentLat, LocationHelper.DEFAULT_RADIUS_METERS, 15
        )
        nearbyStationContainer.removeAllViews()

        if (nearby.isEmpty()) {
            tvNearbyTitle.visibility = View.VISIBLE
            // 标题里已经不再重复附近站点，空态只给结论
            tvNearbyTitle.text = "附近 5 公里内暂无地铁站"
            return
        }

        tvNearbyTitle.visibility = View.VISIBLE
        tvNearbyTitle.text = String.format(
            Locale.getDefault(),
            "附近站点，共 %d 个", nearby.size
        )

        val inflater = LayoutInflater.from(this)
        for (station in nearby) {
            val item: View = inflater.inflate(
                R.layout.item_nearby_station,
                nearbyStationContainer, false
            )

            val tvName: TextView = item.findViewById(R.id.tvNearbyStationName)
            val tvDistance: TextView = item.findViewById(R.id.tvNearbyStationDistance)
            val btnCheckIn: Button = item.findViewById(R.id.btnCheckIn)

            tvName.text = station.name
            tvDistance.text = "距离 " + station.distanceText
            btnCheckIn.setOnClickListener { startCheckInForm(station.name) }
            nearbyStationContainer.addView(item)
        }
    }

    /**
     * 打开打卡表单。
     *
     * @param stationName 站点名
     */
    private fun startCheckInForm(stationName: String?) {
        val intent = Intent(this, CheckInFormActivity::class.java)
        intent.putExtra(CheckInFormActivity.EXTRA_STATION_NAME, stationName)
        startActivity(intent)
    }

    companion object {
        /** 从站点列表直接进入打卡表单时携带的站点名称。 */
        const val EXTRA_STATION_NAME = "station_name"
        /** 从当前定位卡的手动输入入口进入时，直接滚动到手动补卡区。 */
        const val EXTRA_FOCUS_MANUAL = "focus_manual"

        private const val REQUEST_LOCATION_PERMISSION = 1001
    }
}
