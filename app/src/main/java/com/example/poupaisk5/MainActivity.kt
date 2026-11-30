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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 24)
        }
        root.addView(TextView(this).apply { text = "澎湃 SK5"; textSize = 28f })
        root.addView(TextView(this).apply {
            text = "免费 SOCKS5 节点 · 全手机 VPN"
            textSize = 14f
        })
        root.addView(TextView(this).apply {
            text = "选择地区"
            textSize = 18f
            setPadding(0, 24, 0, 8)
        })
        val regions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf(listOf("中国大陆", "香港", "澳门"), listOf("台湾", "新加坡", "日本")).forEach { row ->
            regions.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEach { region ->
                    addView(Button(this@MainActivity).apply {
                        text = region
                        isAllCaps = false
                        setOnClickListener {
                            currentRegion = region
                            regionInfo.text = "当前地区：$region"
                            loadNodes()
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
            })
        }
        root.addView(regions)
        speedInfo = TextView(this).apply {
            text = "实时网速  ↓ 0 KB/s    ↑ 0 KB/s"
            textSize = 18f
            setPadding(0, 14, 0, 8)
        }
        root.addView(speedInfo)
        regionInfo = TextView(this).apply {
            text = "当前地区：中国大陆"
            textSize = 14f
            setPadding(0, 12, 0, 8)
        }
        root.addView(regionInfo)
        root.addView(Button(this).apply {
            text = "刷新免费节点"
            isAllCaps = false
            setOnClickListener { loadNodes(forceRefresh = true) }
        })
        root.addView(Button(this).apply {
            text = "测速并连接最快节点"
            isAllCaps = false
            setOnClickListener { connectFastest() }
        })
        root.addView(Button(this).apply {
            text = "断开连接"
            isAllCaps = false
            setOnClickListener {
                startService(Intent(this@MainActivity, Socks5VpnService::class.java).setAction(Socks5VpnService.ACTION_DISCONNECT))
            }
        })
        status = TextView(this).apply {
            text = "状态：尚未连接"
            textSize = 15f
            setPadding(0, 16, 0, 8)
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "可用节点（点选后测速连接）"
            textSize = 17f
            setPadding(0, 12, 0, 8)
        })
        nodeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(nodeList)
        root.addView(TextView(this).apply {
            text = "提示：免费公共代理由第三方运营，稳定性和隐私无法保证；不要用于网银、支付或敏感账号。当前版本只支持 SOCKS5 节点。"
            textSize = 12f
            setPadding(0, 20, 0, 8)
        })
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
