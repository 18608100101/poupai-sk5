package com.example.poupaisk5

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var status: TextView
    private val repository by lazy { NodeRepository(this) }
    private var receiverRegistered = false
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            status.text = "状态：${intent?.getStringExtra(Socks5VpnService.EXTRA_STATE) ?: "未知"}"
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 32) }
        layout.addView(TextView(this).apply { text = "澎湃 SK5"; textSize = 28f })
        layout.addView(TextView(this).apply { text = "SOCKS5 · 全手机 VPN 模式"; textSize = 14f })
        host = field("服务器 IP / 域名", layout)
        port = field("端口", layout).apply { setText("1080") }
        username = field("用户名", layout)
        password = field("密码", layout).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(Button(this).apply { text = "保存节点"; setOnClickListener { saveNode() } })
        layout.addView(Button(this).apply { text = "授权并连接"; setOnClickListener { connect() } })
        layout.addView(Button(this).apply { text = "断开连接"; setOnClickListener {
            startService(Intent(this@MainActivity, Socks5VpnService::class.java).setAction(Socks5VpnService.ACTION_DISCONNECT))
        } })
        status = TextView(this).apply { text = "状态：尚未连接"; textSize = 15f }
        layout.addView(status)
        setContentView(ScrollView(this).apply { addView(layout) })
        repository.load()?.let { host.setText(it.host); port.setText(it.port.toString()); username.setText(it.username); password.setText(it.password) }
    }
    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, stateReceiver, IntentFilter(Socks5VpnService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }
    override fun onStop() { if (receiverRegistered) unregisterReceiver(stateReceiver); receiverRegistered = false; super.onStop() }
    private val vpnPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result -> if (result.resultCode == Activity.RESULT_OK) startVpn() else status.text = "状态：未获得 VPN 授权" }
    private fun saveNode(): Socks5Config? {
        val config = readConfig()
        val error = config.validate()
        if (error != null) { status.text = "状态：$error"; return null }
        repository.save(config); status.text = "状态：节点已加密保存在本机"; return config
    }
    private fun connect() {
        if (saveNode() == null) return
        val prepare = VpnService.prepare(this)
        if (prepare != null) vpnPermission.launch(prepare) else startVpn()
    }
    private fun startVpn() {
        ContextCompat.startForegroundService(this, Intent(this, Socks5VpnService::class.java))
        status.text = "状态：正在连接..."
    }
    private fun readConfig() = Socks5Config(host.text.toString().trim(), port.text.toString().toIntOrNull() ?: -1, username.text.toString(), password.text.toString())
    private fun field(hintText: String, parent: LinearLayout): EditText {
        val input = EditText(this).apply { hint = hintText }; parent.addView(input); return input
    }
}
