package com.mazdahud.controller

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.syu.ipc.IModuleCallback
import com.syu.ipc.IRemoteModule
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Mazda CX-5 Controller V1.0
 * Verified against 190000000_com.syu.canbus.apk (MazdAllCarSet.java) & 190000000_com.syu.ms.apk:
 * - Service: com.syu.ms / action com.syu.ms.canbus (Module 7)
 * - Command: IRemoteModule.cmd(0, intArrayOf(funcId, value), null, null)
 * - Safety: Never auto-sends commands on startup or slider drag. Excludes Reset All (func 24).
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val SYU_MS_PACKAGE = "com.syu.ms"
        private const val SYU_CANBUS_ACTION = "com.syu.ms.canbus"
        private const val CMD_CAR_SET = 0
        private const val PREFS_NAME = "mazda_cx5_controller_prefs"
    }

    private lateinit var tvConnStatus: TextView
    private lateinit var tvLastAction: TextView
    private lateinit var btnReconnect: Button
    private lateinit var contentContainer: LinearLayout
    private lateinit var tabHud: Button
    private lateinit var tabDoors: Button
    private lateinit var tabLights: Button
    private lateinit var tabSafety: Button
    private lateinit var prefs: SharedPreferences

    private var remoteModule: IRemoteModule? = null
    private var isBound = false
    private var currentTab = 0

    private val logEntries = JSONArray()
    private val logBuffer = StringBuilder()

    private val moduleCallback = object : IModuleCallback.Stub() {
        override fun update(updateCode: Int, ints: IntArray?, flts: FloatArray?, strs: Array<out String>?) {
            if (ints != null && ints.isNotEmpty()) {
                val v = ints[0]
                runOnUiThread {
                    appendLog("FEEDBACK", "DATA[$updateCode] = $v")
                }
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val proxy = IRemoteModule.Stub.asInterface(service)
            remoteModule = proxy
            if (proxy == null) {
                tvConnStatus.text = "FYT: Lỗi Binder"
                tvConnStatus.setTextColor(Color.parseColor("#E74C3C"))
                appendLog("ERROR", "IRemoteModule.Stub.asInterface tra ve null")
                return
            }
            tvConnStatus.text = "FYT: Đã kết nối"
            tvConnStatus.setTextColor(Color.parseColor("#82E0AA"))
            appendLog("INFO", "Da ket noi com.syu.ms.canbus thanh cong.")

            try {
                for (code in 7..14) {
                    proxy.register(moduleCallback, code, 1)
                }
            } catch (e: Throwable) {
                appendLog("WARN", "Khong dang ky duoc callback phan hoi: ${e.message}")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteModule = null
            tvConnStatus.text = "FYT: Mất kết nối"
            tvConnStatus.setTextColor(Color.parseColor("#F5B041"))
            appendLog("WARN", "Mat ket noi com.syu.ms.canbus.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        tvConnStatus = findViewById(R.id.tvConnStatus)
        tvLastAction = findViewById(R.id.tvLastAction)
        btnReconnect = findViewById(R.id.btnReconnect)
        contentContainer = findViewById(R.id.contentContainer)
        tabHud = findViewById(R.id.tabHud)
        tabDoors = findViewById(R.id.tabDoors)
        tabLights = findViewById(R.id.tabLights)
        tabSafety = findViewById(R.id.tabSafety)

        btnReconnect.setOnClickListener { reconnectService() }
        tabHud.setOnClickListener { selectTab(0) }
        tabDoors.setOnClickListener { selectTab(1) }
        tabLights.setOnClickListener { selectTab(2) }
        tabSafety.setOnClickListener { selectTab(3) }

        appendLog("INIT", "Mazda CX-5 Controller V1.0 khoi dong. Chua gui lenh nao toi xe.")
        connectService()
        selectTab(0)
    }

    private fun connectService() {
        if (isBound) return
        try {
            val intent = Intent(SYU_CANBUS_ACTION).setPackage(SYU_MS_PACKAGE)
            val ok = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            if (ok) {
                isBound = true
                tvConnStatus.text = "FYT: Đang kết nối..."
                tvConnStatus.setTextColor(Color.parseColor("#F7DC6F"))
            } else {
                tvConnStatus.text = "FYT: Không kết nối được"
                tvConnStatus.setTextColor(Color.parseColor("#E74C3C"))
                appendLog("ERROR", "bindService tra ve false.")
            }
        } catch (e: Throwable) {
            tvConnStatus.text = "FYT: Lỗi kết nối"
            tvConnStatus.setTextColor(Color.parseColor("#E74C3C"))
            appendLog("ERROR", "Loi bindService: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun reconnectService() {
        if (isBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Throwable) {
            }
            isBound = false
            remoteModule = null
        }
        connectService()
    }

    private fun sendCarCommand(funcId: Int, value: Int, minVal: Int, maxVal: Int, label: String, displayVal: String) {
        val proxy = remoteModule
        if (proxy == null) {
            tvLastAction.text = "Chưa kết nối FYT! Hãy bấm 'Kết nối lại'."
            tvLastAction.setTextColor(Color.parseColor("#F5B041"))
            appendLog("ERROR", "Gui that bai ($label): chua ket noi FYT.")
            return
        }
        val safeVal = value.coerceIn(minVal, maxVal)
        try {
            proxy.cmd(CMD_CAR_SET, intArrayOf(funcId, safeVal), null, null)
            prefs.edit().putInt("func_$funcId", safeVal).apply()
            val msg = "Đã gửi: $label = $displayVal (cmd 0, [$funcId, $safeVal])"
            tvLastAction.text = msg
            tvLastAction.setTextColor(Color.parseColor("#82E0AA"))
            appendLog("CMD_SENT", msg)
        } catch (e: RemoteException) {
            tvLastAction.text = "Lỗi IPC: ${e.message}"
            tvLastAction.setTextColor(Color.parseColor("#E74C3C"))
            appendLog("ERROR", "RemoteException ($label): ${e.message}")
        } catch (e: Throwable) {
            tvLastAction.text = "Lỗi: ${e.javaClass.simpleName}"
            tvLastAction.setTextColor(Color.parseColor("#E74C3C"))
            appendLog("ERROR", "Loi ($label): ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun selectTab(tabIndex: Int) {
        currentTab = tabIndex
        val tabs = listOf(tabHud, tabDoors, tabLights, tabSafety)
        tabs.forEachIndexed { i, btn ->
            btn.setBackgroundColor(if (i == tabIndex) Color.parseColor("#2E86C1") else Color.parseColor("#2C3E50"))
            btn.setTextColor(Color.WHITE)
        }

        contentContainer.removeAllViews()
        when (tabIndex) {
            0 -> buildHudTab()
            1 -> buildDoorsTab()
            2 -> buildLightsTab()
            3 -> buildSafetyAndLogTab()
        }
    }

    private fun buildHudTab() {
        addSectionTitle("ĐIỀU KHIỂN HUD (ACTIVE DRIVING DISPLAY)")

        // 1. HUD Height (func 14, 0..26, offset -13)
        addSliderCard(
            title = "Chiều cao HUD (Height)",
            funcId = 14,
            minVal = 0,
            maxVal = 26,
            defaultVal = 13,
            offset = -13,
            presets = listOf(0 to "Thấp nhất (-13)", 6 to "Thấp (-7)", 13 to "Giữa (0)", 20 to "Cao (+7)", 26 to "Cao nhất (+13)")
        )

        // 2. HUD Brightness Auto/Manual (func 15, 0=Auto, 1=Manual)
        addChoiceCard(
            title = "Chế độ độ sáng HUD (Auto / Manual)",
            funcId = 15,
            options = listOf("Tự động (Auto)", "Thủ công (Manual)"),
            defaultVal = 0
        )

        // 3. HUD Brightness Level (func 16, 0..40, offset -20)
        addSliderCard(
            title = "Mức độ sáng HUD (Brightness)",
            funcId = 16,
            minVal = 0,
            maxVal = 40,
            defaultVal = 20,
            offset = -20,
            presets = listOf(0 to "Tối nhất (-20)", 10 to "-10", 20 to "Giữa (0)", 30 to "+10", 40 to "Sáng nhất (+20)")
        )

        // 4. HUD Calibration / Tilt (func 19, 0..4, offset -2)
        addSliderCard(
            title = "Căn chỉnh góc nghiêng HUD (Calibration)",
            funcId = 19,
            minVal = 0,
            maxVal = 4,
            defaultVal = 2,
            offset = -2,
            presets = listOf(0 to "-2", 1 to "-1", 2 to "0 (Chuẩn)", 3 to "+1", 4 to "+2")
        )

        // 5. HUD On/Off (func 17)
        addChoiceCard(
            title = "Bật / Tắt màn hình HUD (Active Driving Display)",
            funcId = 17,
            options = listOf("Tắt (Off)", "Bật (On)"),
            defaultVal = 1
        )

        // 6. HUD Navigation Display (func 18)
        addChoiceCard(
            title = "Hiển thị dẫn đường trên HUD (Navigation)",
            funcId = 18,
            options = listOf("Tắt (Off)", "Bật (On)"),
            defaultVal = 1
        )
    }

    private fun buildDoorsTab() {
        addSectionTitle("CỬA & KHÓA (VEHICLE PERSONALIZATION)")

        addChoiceCard(
            title = "Chế độ khóa tự động (Auto-lock mode)",
            funcId = 2,
            options = listOf(
                "0: Tắt (Off)",
                "1: Khóa khi xe chạy",
                "2: Khóa khi chạy / Mở khi tắt máy",
                "3: Khóa khi rời P (Exit parking)",
                "4: Khóa khi rời P / Mở khi về P"
            ),
            defaultVal = 3
        )

        addChoiceCard(
            title = "Âm lượng khóa không chìa (Keyless lock volume)",
            funcId = 1,
            options = listOf("0: Tắt (Off)", "1: Nhỏ (Low)", "2: Vừa (Medium)", "3: Lớn (High)"),
            defaultVal = 2
        )

        addChoiceCard(
            title = "Thời gian tự khóa lại (Auto-relock time)",
            funcId = 3,
            options = listOf("0: 30 giây", "1: 60 giây", "2: 90 giây"),
            defaultVal = 0
        )

        addChoiceCard(
            title = "Chế độ mở khóa (Unlock mode)",
            funcId = 4,
            options = listOf("0: Mở tất cả cửa (All Doors)", "1: Mở cửa lái trước (Driver First)"),
            defaultVal = 0
        )

        addChoiceCard(
            title = "Tự động khóa khi rời xe (Walk-away lock)",
            funcId = 5,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Xi-nhan 1 chạm 3 nháy (3-flash turn signal)",
            funcId = 6,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Âm lượng xi-nhan (Turn signal volume)",
            funcId = 7,
            options = listOf("0: Nhỏ (Low)", "1: Lớn (High)"),
            defaultVal = 0
        )
    }

    private fun buildLightsTab() {
        addSectionTitle("ĐÈN & GẠT MƯA (LIGHTING & WIPERS)")

        addChoiceCard(
            title = "Gạt mưa tự động (Auto wipers)",
            funcId = 0,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Đèn pha tự động (Auto headlight)",
            funcId = 10,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Độ nhạy bật đèn tự động (Auto light sensitivity)",
            funcId = 13,
            options = listOf("0: Tối nhất (Dark)", "1: Hơi tối", "2: Trung bình", "3: Hơi sáng", "4: Sáng nhất (Light)"),
            defaultVal = 2
        )

        addChoiceCard(
            title = "Tự tắt đèn nội thất khi mở cửa (Door open light off)",
            funcId = 8,
            options = listOf("0: 10 phút", "1: 30 phút", "2: 60 phút"),
            defaultVal = 0
        )

        addChoiceCard(
            title = "Tự tắt đèn nội thất khi đóng cửa (Door close light off)",
            funcId = 9,
            options = listOf("0: 7.5 giây", "1: 15 giây", "2: 30 giây", "3: 60 giây"),
            defaultVal = 0
        )

        addChoiceCard(
            title = "Cảnh báo quên tắt đèn (Headlight off reminder)",
            funcId = 11,
            options = listOf("0: Tắt (Off)", "1: Nhỏ (Low)", "2: Lớn (High)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Hẹn giờ tắt đèn pha (Headlight off timer)",
            funcId = 12,
            options = listOf("0: Tắt (Off)", "1: 30 giây", "2: 60 giây", "3: 90 giây", "4: 120 giây"),
            defaultVal = 1
        )
    }

    private fun buildSafetyAndLogTab() {
        addSectionTitle("AN TOÀN & CẢNH BÁO (SAFETY & ALERTS)")

        addChoiceCard(
            title = "Âm lượng cảnh báo điểm mù BSM (Blind spot volume)",
            funcId = 21,
            options = listOf("0: Tắt (Off)", "1: Nhỏ (Low)", "2: Lớn (High)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Phanh thông minh trong thành phố (Smart Brake / SCBS)",
            funcId = 20,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Đồng bộ Eco & Trip A",
            funcId = 22,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Cảnh báo va chạm phía trước (Warning mode)",
            funcId = 25,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Khoảng cách cảnh báo va chạm (Warning distance)",
            funcId = 26,
            options = listOf("0: Gần (Near)", "1: Xa (Far)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Âm lượng cảnh báo va chạm (Warning volume)",
            funcId = 27,
            options = listOf("0: Tắt (Off)", "1: Nhỏ (Low)", "2: Lớn (High)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Cảnh báo khoảng cách DRSS (DRSS mode)",
            funcId = 28,
            options = listOf("0: Tắt (Off)", "1: Bật (On)"),
            defaultVal = 1
        )

        addChoiceCard(
            title = "Khoảng cách DRSS (DRSS distance)",
            funcId = 29,
            options = listOf("0: Gần (Near)", "1: Trung bình (Mid)", "2: Xa (Far)"),
            defaultVal = 1
        )

        addSectionTitle("NHẬT KÝ HOẠT ĐỘNG")
        val btnExport = Button(this).apply {
            text = "Xuất file Log (TXT + JSON)"
            isAllCaps = false
            setOnClickListener { exportLogs() }
        }
        contentContainer.addView(btnExport)

        val tvLogView = TextView(this).apply {
            text = logBuffer.toString()
            setTextColor(Color.parseColor("#EAECEE"))
            textSize = 11f
            setPadding(8, 12, 8, 12)
            setTextIsSelectable(true)
        }
        contentContainer.addView(tvLogView)
    }

    private fun addSectionTitle(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#F7DC6F"))
            textSize = 14f
            setPadding(0, 6, 0, 10)
        }
        contentContainer.addView(tv)
    }

    private fun addSliderCard(
        title: String,
        funcId: Int,
        minVal: Int,
        maxVal: Int,
        defaultVal: Int,
        offset: Int,
        presets: List<Pair<Int, String>>
    ) {
        val saved = prefs.getInt("func_$funcId", defaultVal).coerceIn(minVal, maxVal)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#243342"))
            setPadding(14, 12, 14, 12)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 12
            layoutParams = lp
        }

        val tvTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
        }

        fun formatVal(v: Int): String {
            val d = v + offset
            return if (d > 0) "+$d" else "$d"
        }

        fun updateTitle(v: Int) {
            tvTitle.text = "$title — Chọn: $v (Hiển thị: ${formatVal(v)})"
        }
        updateTitle(saved)
        card.addView(tvTitle)

        val rowSlider = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }

        val seek = SeekBar(this).apply {
            max = maxVal - minVal
            progress = saved - minVal
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnMinus = Button(this).apply {
            text = "-1"
            setOnClickListener {
                val next = (seek.progress + minVal - 1).coerceIn(minVal, maxVal)
                seek.progress = next - minVal
                updateTitle(next)
            }
        }
        val btnPlus = Button(this).apply {
            text = "+1"
            setOnClickListener {
                val next = (seek.progress + minVal + 1).coerceIn(minVal, maxVal)
                seek.progress = next - minVal
                updateTitle(next)
            }
        }
        val btnApply = Button(this).apply {
            text = "Áp dụng"
            isAllCaps = false
            setBackgroundColor(Color.parseColor("#27AE60"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val target = seek.progress + minVal
                sendCarCommand(funcId, target, minVal, maxVal, title, formatVal(target))
            }
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                updateTitle(progress + minVal)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        rowSlider.addView(btnMinus)
        rowSlider.addView(seek)
        rowSlider.addView(btnPlus)
        rowSlider.addView(btnApply)
        card.addView(rowSlider)

        if (presets.isNotEmpty()) {
            val rowPresets = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for ((pVal, pLabel) in presets) {
                val b = Button(this).apply {
                    text = pLabel
                    isAllCaps = false
                    textSize = 11f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        seek.progress = (pVal - minVal).coerceIn(0, maxVal - minVal)
                        updateTitle(pVal)
                    }
                }
                rowPresets.addView(b)
            }
            card.addView(rowPresets)
        }

        contentContainer.addView(card)
    }

    private fun addChoiceCard(
        title: String,
        funcId: Int,
        options: List<String>,
        defaultVal: Int
    ) {
        val saved = prefs.getInt("func_$funcId", defaultVal).coerceIn(0, options.size - 1)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#243342"))
            setPadding(14, 10, 14, 10)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 10
            layoutParams = lp
        }

        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
        }

        val spinner = Spinner(this).apply {
            val adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, options)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            this.adapter = adapter
            setSelection(saved)
            setBackgroundColor(Color.parseColor("#34495E"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f)
        }

        val btnApply = Button(this).apply {
            text = "Áp dụng"
            isAllCaps = false
            setBackgroundColor(Color.parseColor("#27AE60"))
            setTextColor(Color.WHITE)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginStart = 10
            layoutParams = lp
            setOnClickListener {
                val idx = spinner.selectedItemPosition
                sendCarCommand(funcId, idx, 0, options.size - 1, title, options[idx])
            }
        }

        card.addView(tvTitle)
        card.addView(spinner)
        card.addView(btnApply)
        contentContainer.addView(card)
    }

    private fun exportLogs() {
        try {
            val baseDir = getExternalFilesDir(null) ?: cacheDir
            val logDir = File(baseDir, "logs")
            if (!logDir.exists()) logDir.mkdirs()

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val txtFile = File(logDir, "mazda_cx5_ctrl_$stamp.txt")
            val jsonFile = File(logDir, "mazda_cx5_ctrl_$stamp.json")

            txtFile.writeText(logBuffer.toString(), Charsets.UTF_8)
            val root = JSONObject().apply {
                put("app", "Mazda CX-5 Controller V1.0")
                put("events", logEntries)
            }
            jsonFile.writeText(root.toString(2), Charsets.UTF_8)

            tvLastAction.text = "Đã lưu log: ${txtFile.name}"
            appendLog("EXPORT", "Da luu log: ${txtFile.absolutePath}")
        } catch (e: Throwable) {
            tvLastAction.text = "Lỗi lưu log: ${e.message}"
            appendLog("ERROR", "Loi luu log: ${e.message}")
        }
    }

    private fun appendLog(level: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "[$ts][$level] $message"
        logBuffer.append(line).append("\n")
        logEntries.put(JSONObject().apply {
            put("time", ts)
            put("level", level)
            put("message", message)
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            for (code in 7..14) {
                remoteModule?.unregister(moduleCallback, code)
            }
        } catch (_: Throwable) {
        }
        if (isBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Throwable) {
            }
            isBound = false
        }
    }
}
