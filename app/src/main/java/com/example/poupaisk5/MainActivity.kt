package com.example.poupaisk5

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.net.TrafficStats
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var nodeList: LinearLayout
    private lateinit var regionInfo: TextView

    private lateinit var speedInfo: TextView
    private val speedHandler = Handler(Looper.getMainLooper())
    private var lastRx = TrafficStats.getUidRxBytes(Process.myUid())
    private var lastTx = TrafficStats.getUidTxBytes(Process.myUid())
    private var lastSpeedAt = System.currentTimeMillis()
    private val speedTicker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val rx = TrafficStats.getUidRxBytes(Process.myUid())
            val tx = TrafficStats.getUidTxBytes(Process.myUid())
            val seconds = ((now - lastSpeedAt).coerceAtLeast(1)) / 1000.0
            if (rx >= 0 && tx >= 0 && lastRx >= 0 && lastTx >= 0) {
                val down = ((rx - lastRx).coerceAtLeast(0) / seconds).toLong()
                val up = ((tx - lastTx).coerceAtLeast(0) / seconds).toLong()
                speedInfo.text = "实时网速  ↓ ${formatRate(down)}    ↑ ${formatRate(up)}"
            } else speedInfo.text = "实时网速：暂不可读取"
            lastRx = rx; lastTx = tx; lastSpeedAt = now
            speedHandler.postDelayed(this, 1000)
        }
    }
    private fun formatRate(rate: Long): String =
        if (rate >= 1024 * 1024) "${"%.2f".format(rate / 1024.0 / 1024.0)} MB/s"
        else "${"%.1f".format(rate / 1024.0)} KB/s"

    private val repository by lazy { NodeRepository(this) }
    private val executor = Executors.newFixedThreadPool(10)
    private var receiverRegistered = false
    private var currentRegion = "中国大陆"
    private var loadedNodes = emptyList<FreeNode>()
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            status.text = "状态：${intent?.getStringExtra(Socks5VpnService.EXTRA_STATE) ?: "未知"}"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = android.graphics.Color.rgb(244, 247, 252)
        val ink = android.graphics.Color.rgb(25, 45, 78)
        val blue = android.graphics.Color.rgb(38, 100, 210)
        val muted = android.graphics.Color.rgb(105, 122, 146)
        window.statusBarColor = page
        window.navigationBarColor = android.graphics.Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        fun panel(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 18, 20, 18)
            setBackgroundColor(android.graphics.Color.WHITE)
            elevation = 3f
        }
        fun button(value: String, color: Int, action: () -> Unit) =
            Button(this).apply {
                text = value
                isAllCaps = false
                textSize = 14f
                setTextColor(if (color == blue) android.graphics.Color.WHITE else ink)
                backgroundTintList = android.content.res.ColorStateList.valueOf(color)
                setOnClickListener { action() }
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 24)
            setBackgroundColor(page)
        }
        val header = panel().apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(android.graphics.Color.rgb(22, 51, 98), blue)
            ).apply { cornerRadius = 28f }
            addView(label("POUPAI  ·  SK5", 12f, android.graphics.Color.rgb(198, 220, 255), true))
            addView(label("澎湃 SK5", 29f, android.graphics.Color.WHITE, true).apply {
                setPadding(0, 8, 0, 4)
            })
            addView(label("免费 SOCKS5 节点连接工具", 14f, android.graphics.Color.WHITE))
            status = label("尚未连接", 14f, android.graphics.Color.WHITE, true).apply {
                setPadding(0, 18, 0, 0)
            }
            addView(status)
        }
        root.addView(header)

        val speedPanel = panel()
        speedPanel.addView(label("实时网络速度", 13f, muted, true))
        speedInfo = label("↓ 0 KB/s       ↑ 0 KB/s", 22f, ink, true).apply {
            setPadding(0, 8, 0, 0)
        }
        speedPanel.addView(speedInfo)
        root.addView(speedPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })

        val regionPanel = panel()
        regionPanel.addView(label("选择节点地区", 18f, ink, true))
        regionPanel.addView(label("选择希望连接的线路位置", 12f, muted).apply {
            setPadding(0, 5, 0, 12)
        })
        val regionButtons = mutableListOf<Button>()
        listOf(listOf("中国大陆", "香港", "澳门"), listOf("台湾", "新加坡", "日本")).forEach { group ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEach { region ->
                val b = Button(this).apply {
                    text = region
                    isAllCaps = false
                    textSize = 12f
                    backgroundTintList = android.content.res.ColorStateList.valueOf(
                        if (region == currentRegion) blue else android.graphics.Color.rgb(232, 240, 251)
                    )
                    setTextColor(if (region == currentRegion) android.graphics.Color.WHITE else ink)
                    setOnClickListener {
                        currentRegion = region
                        regionInfo.text = "当前地区：$region"
                        regionButtons.forEach { item ->
                            val selected = item.text.toString() == currentRegion
                            item.backgroundTintList = android.content.res.ColorStateList.valueOf(
                                if (selected) blue else android.graphics.Color.rgb(232, 240, 251)
                            )
                            item.setTextColor(if (selected) android.graphics.Color.WHITE else ink)
                        }
                        loadNodes()
                    }
                }
                regionButtons.add(b)
                line.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5 })
            }
            regionPanel.addView(line)
        }
        regionInfo = label("当前地区：中国大陆", 12f, muted).apply { setPadding(0, 10, 0, 0) }
        regionPanel.addView(regionInfo)
        root.addView(regionPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })

        val controlPanel = panel()
        controlPanel.addView(label("连接控制", 18f, ink, true))
        controlPanel.addView(label("自动检测节点，优先选择响应更快的线路", 12f, muted).apply {
            setPadding(0, 5, 0, 10)
        })
        controlPanel.addView(button("测速并连接最快节点", blue) { connectFastest() })
        controlPanel.addView(button("刷新免费节点", android.graphics.Color.rgb(232, 240, 251)) {
            loadNodes(forceRefresh = true)
        })
        controlPanel.addView(button("断开连接", android.graphics.Color.rgb(255, 232, 232)) {
            startService(Intent(this@MainActivity, Socks5VpnService::class.java).setAction(Socks5VpnService.ACTION_DISCONNECT))
        })
        root.addView(controlPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })

        val listPanel = panel()
        listPanel.addView(label("可用节点", 18f, ink, true))
        listPanel.addView(label("点击节点可单独测速连接", 12f, muted).apply { setPadding(0, 4, 0, 8) })
        nodeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listPanel.addView(nodeList)
        root.addView(listPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })
        root.addView(label(
            "安全提示：免费公共代理由第三方运营，稳定性和隐私无法保证。请勿用于网银、支付或敏感账号。",
            11f, muted
        ).apply { setPadding(4, 12, 4, 0) })

        setContentView(ScrollView(this).apply { addView(root) })
        scheduleSixHourRefresh()
        speedHandler.post(speedTicker)
        loadNodes()
    }

    override fun onStart() {
        super.onStart()
        lastRx = TrafficStats.getUidRxBytes(Process.myUid())
        lastTx = TrafficStats.getUidTxBytes(Process.myUid())
        lastSpeedAt = System.currentTimeMillis()
        speedHandler.removeCallbacks(speedTicker)
        speedHandler.post(speedTicker)
        ContextCompat.registerReceiver(this, stateReceiver, IntentFilter(Socks5VpnService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    override fun onStop() {
        if (receiverRegistered) unregisterReceiver(stateReceiver)
        receiverRegistered = false
        speedHandler.removeCallbacks(speedTicker)
        super.onStop()
    }

    private val vpnPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) startVpn()
        else status.text = "状态：未获得 VPN 授权"
    }

    private fun scheduleSixHourRefresh() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<FreeNodeRefreshWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "poupai_sk5_free_node_refresh",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun loadNodes(forceRefresh: Boolean = false) {
        status.text = "状态：正在获取$currentRegion 免费节点..."
        nodeList.removeAllViews()
        executor.execute {
            try {
                val nodes = repository.fetchFreeNodes(currentRegion, forceRefresh)
                runOnUiThread {
                    loadedNodes = nodes
                    status.text = "状态：获取到 ${nodes.size} 个候选节点（尚未逐个测速）"
                    if (nodes.isEmpty()) {
                        nodeList.addView(TextView(this).apply { text = "当前地区暂时没有 SOCKS5 节点，请稍后刷新。" })
                    } else {
                        nodes.take(40).forEachIndexed { index, node ->
                            val row = Button(this).apply {
                                isAllCaps = false
                                setOnClickListener { probeAndConnect(node) }
                            }
                            var placeLabel = "归属地：查询中..."
                            var speedLabel = "响应延迟：测速中..."
                            fun updateNodeRow() {
                                if (row.parent != null) {
                                    row.text = "\${index + 1}. \${node.host}:\${node.port}  ·  \${node.region}\n$speedLabel\n$placeLabel"
                                }
                            }
                            updateNodeRow()
                            nodeList.addView(row)
                            executor.execute {
                                val latency = repository.probe(node)
                                runOnUiThread {
                                    speedLabel = if (latency == null) "响应延迟：连接失败/暂不可测" else "响应延迟：\${latency} ms"
                                    updateNodeRow()
                                }
                            }
                            executor.execute {
                                val details = repository.lookupIpDetails(node.host)
                                runOnUiThread {
                                    placeLabel = if (details == null) {
                                        "归属地：暂时无法查询"
                                    } else {
                                        val place = listOf(details.country, details.region, details.city)
                                            .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                                        val isp = details.isp.ifBlank { "未知运营商" }
                                        "归属地：\${place.ifBlank { "未知地区" }}  ·  运营商：$isp"
                                    }
                                    updateNodeRow()
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread { status.text = "状态：获取失败：${t.message ?: "网络错误"}" }
            }
        }
    }

    private fun probeAndConnect(node: FreeNode) {
        status.text = "状态：正在检测 ${node.host}:${node.port}..."
        executor.execute {
            val latency = repository.probe(node)
            runOnUiThread {
                if (latency == null) status.text = "状态：节点无响应或 SOCKS5 握手失败，请换一个节点"
                else {
                    status.text = "状态：节点检测通过，延迟 ${latency} ms，正在连接..."
                    saveAndRequestVpn(node)
                }
            }
        }
    }

    private fun connectFastest() {
        if (loadedNodes.isEmpty()) {
            loadNodes()
            status.text = "状态：请先获取节点，完成后再点测速连接"
            return
        }
        status.text = "状态：正在并发检测节点，请稍候..."
        val candidates = loadedNodes.take(30)
        executor.execute {
            val futures = candidates.map { node ->
                executor.submit<Pair<FreeNode, Long?>> { node to repository.probe(node) }
            }
            val results = futures.mapNotNull { future ->
                runCatching { future.get() }.getOrNull()
            }.filter { it.second != null }.sortedBy { it.second }
            runOnUiThread {
                val best = results.firstOrNull()
                if (best == null) status.text = "状态：暂时没有检测通过的节点，请刷新或换地区"
                else {
                    status.text = "状态：最快节点 ${best.first.host}，延迟 ${best.second} ms，正在连接..."
                    saveAndRequestVpn(best.first)
                }
            }
        }
    }

    private fun saveAndRequestVpn(node: FreeNode) {
        repository.save(Socks5Config(node.host, node.port))
        val prepare = VpnService.prepare(this)
        if (prepare != null) vpnPermission.launch(prepare) else startVpn()
    }

    private fun startVpn() {
        ContextCompat.startForegroundService(this, Intent(this, Socks5VpnService::class.java))
        status.text = "状态：正在启动 VPN..."
    }
}
