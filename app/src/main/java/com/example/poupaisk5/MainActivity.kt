package com.example.poupaisk5

import android.app.Activity\nimport android.content.res.ColorStateList\nimport android.graphics.Color\nimport android.graphics.drawable.GradientDrawable\nimport android.view.Gravity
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
import androidx.appcompat.app.AppCompatActivity\nimport com.google.android.material.button.MaterialButton\nimport com.google.android.material.card.MaterialCardView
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
        val page = Color.rgb(244, 247, 252)
        val navy = Color.rgb(20, 39, 72)
        val blue = Color.rgb(42, 104, 222)
        val muted = Color.rgb(111, 126, 148)
        window.statusBarColor = page
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
            setBackgroundColor(page)
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(24, 54, 103), Color.rgb(40, 105, 208))).apply {
                cornerRadius = dp(24).toFloat()
            }
        }
        hero.addView(makeText("POUPAI  ·  SK5", 12, Color.rgb(190, 216, 255), true))
        hero.addView(makeText("澎湃 SK5", 29, Color.WHITE, true).apply {
            setPadding(0, dp(8), 0, dp(4))
        })
        hero.addView(makeText("免费 SOCKS5 节点连接工具", 14, Color.rgb(222, 234, 255)))
        status = makeText("尚未连接", 14, Color.WHITE, true).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(45, 255, 255, 255)); cornerRadius = dp(12).toFloat()
            }
        }
        hero.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        root.addView(hero)

        val speedCard = makeCard()
        val speedColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        speedColumn.addView(makeText("实时网络速度", 13, muted, true))
        speedInfo = makeText("↓ 0.0 KB/s     ↑ 0.0 KB/s", 23, navy, true).apply {
            setPadding(0, dp(8), 0, 0)
        }
        speedColumn.addView(speedInfo)
        speedColumn.addView(makeText("下载速度                         上传速度", 11, muted).apply {
            setPadding(0, dp(5), 0, 0)
        })
        speedCard.addView(speedColumn)
        root.addView(speedCard, sectionParams())

        val regionCard = makeCard()
        val regionColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        regionColumn.addView(makeText("选择节点地区", 17, navy, true))
        regionColumn.addView(makeText("选择你希望连接的线路位置", 12, muted).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        val regionButtons = mutableListOf<MaterialButton>()
        listOf("中国大陆", "香港", "澳门", "台湾", "新加坡", "日本").chunked(3).forEach { group ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEach { region ->
                val button = MaterialButton(this).apply {
                    text = region
                    isAllCaps = false
                    textSize = 13f
                    cornerRadius = dp(12)
                    insetTop = dp(3); insetBottom = dp(3)
                    setPadding(dp(4), 0, dp(4), 0)
                    val selected = region == currentRegion
                    backgroundTintList = ColorStateList.valueOf(if (selected) blue else Color.rgb(237, 243, 252))
                    setTextColor(if (selected) Color.WHITE else navy)
                    strokeWidth = 0
                    setOnClickListener {
                        currentRegion = region
                        regionInfo.text = "当前地区：$region"
                        regionButtons.forEach { b ->
                            val active = b.text == currentRegion
                            b.backgroundTintList = ColorStateList.valueOf(if (active) blue else Color.rgb(237, 243, 252))
                            b.setTextColor(if (active) Color.WHITE else navy)
                        }
                        loadNodes()
                    }
                }
                regionButtons.add(button)
                row.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    marginEnd = dp(6)
                })
            }
            regionColumn.addView(row)
            if (group.first() != "中国大陆") row.setPadding(0, dp(5), 0, 0)
        }
        regionInfo = makeText("当前地区：中国大陆", 12, muted).apply {
            setPadding(0, dp(12), 0, 0)
        }
        regionColumn.addView(regionInfo)
        regionCard.addView(regionColumn)
        root.addView(regionCard, sectionParams())

        val actionCard = makeCard()
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        actions.addView(makeText("连接控制", 17, navy, true))
        actions.addView(makeText("自动测速，优先选择响应更快的节点", 12, muted).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        actions.addView(makeActionButton("测速并连接最快节点", blue, Color.WHITE) { connectFastest() },
            LinearLayout.LayoutParams(-1, dp(52)))
        actions.addView(makeActionButton("刷新免费节点", Color.rgb(231, 239, 252), Color.rgb(38, 91, 175)) {
            loadNodes(forceRefresh = true)
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
        actions.addView(makeActionButton("断开连接", Color.rgb(255, 239, 239), Color.rgb(190, 65, 65)) {
            startService(Intent(this@MainActivity, Socks5VpnService::class.java).setAction(Socks5VpnService.ACTION_DISCONNECT))
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(9) })
        actionCard.addView(actions)
        root.addView(actionCard, sectionParams())

        val nodesCard = makeCard()
        val nodesColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(makeText("可用节点", 17, navy, true), LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(makeText("点击节点可单独测速", 11, muted))
        nodesColumn.addView(heading)
        nodeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        nodesColumn.addView(nodeList)
        nodesCard.addView(nodesColumn)
        root.addView(nodesCard, sectionParams())

        root.addView(makeText(
            "安全提示：免费公共代理由第三方运营，稳定性和隐私无法保证。请勿用于网银、支付或敏感账号。本版本仅支持 SOCKS5 节点。",
            11, muted
        ).apply { setPadding(dp(4), dp(12), dp(4), 0) })

        setContentView(ScrollView(this).apply {
            clipToPadding = false
            addView(root)
        })
        scheduleSixHourRefresh()
        speedHandler.post(speedTicker)
        loadNodes()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeText(value: String, size: Int, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun makeCard() = MaterialCardView(this).apply {
        radius = dp(20).toFloat()
        cardElevation = dp(2).toFloat()
        setCardBackgroundColor(Color.WHITE)
        strokeWidth = dp(1)
        strokeColor = Color.rgb(232, 237, 245)
    }

    private fun sectionParams() = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(14)
    }

    private fun makeActionButton(label: String, bg: Int, fg: Int, action: () -> Unit) =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            cornerRadius = dp(14)
            insetTop = 0; insetBottom = 0
            backgroundTintList = ColorStateList.valueOf(bg)
            setTextColor(fg)
            setOnClickListener { action() }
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
                                text = "${index + 1}. ${node.host}:${node.port}  ·  ${node.region}\\n地址信息：查询中..."
                                isAllCaps = false
                                setOnClickListener { probeAndConnect(node) }
                            }
                            nodeList.addView(row)
                            executor.execute {
                                val details = repository.lookupIpDetails(node.host)
                                runOnUiThread {
                                    if (row.parent != null) {
                                        row.text = if (details == null) {
                                            "${index + 1}. ${node.host}:${node.port}  ·  ${node.region}\\n地址信息：暂时无法查询（IP 地理位置可能不准确）"
                                        } else {
                                            val place = listOf(details.country, details.region, details.city).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                                            val isp = details.isp.ifBlank { "运营商未知" }
                                            val zone = details.timezone.takeIf { it.isNotBlank() }?.let { "\\n时区：$it" }.orEmpty()
                                            "${index + 1}. ${node.host}:${node.port}  ·  ${node.region}\\n归属地：${place.ifBlank { "未知" }}\\n运营商：$isp$zone"
                                        }
                                    }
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
