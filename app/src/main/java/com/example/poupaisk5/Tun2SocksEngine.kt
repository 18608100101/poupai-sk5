package com.example.poupaisk5

import android.content.Context
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.File

/**
 * JNI adapter for HevSocks5Tunnel.
 * The native library consumes the Android VPN TUN file descriptor.
 */
class Tun2SocksEngine(private val context: Context) {
    private var configFile: File? = null
    private var started = false

    @Synchronized
    fun start(tun: ParcelFileDescriptor, config: Socks5Config) {
        check(!started) { "转发引擎已经启动" }
        val yaml = buildString {
            appendLine("tunnel:")
            appendLine("  name: 'poupai-sk5'")
            appendLine("  mtu: 1500")
            appendLine("  ipv4: '10.77.0.2'")
            appendLine("  ipv6: 'fd77::2'")
            appendLine("socks5:")
            appendLine("  address: '${yamlQuote(config.host)}'")
            appendLine("  port: ${config.port}")
            appendLine("  udp: 'udp'")
            if (config.username.isNotEmpty() || config.password.isNotEmpty()) {
                require(config.username.isNotEmpty() && config.password.isNotEmpty()) {
                    "SOCKS5 用户名和密码必须同时填写"
                }
                appendLine("  username: '${yamlQuote(config.username)}'")
                appendLine("  password: '${yamlQuote(config.password)}'")
            }
            appendLine("misc:")
            appendLine("  log-level: 'warn'")
        }
        val file = File(context.filesDir, "hev-socks5-tunnel.yml")
        file.writeText(yaml, Charsets.UTF_8)
        configFile = file
        check(TProxyService.TProxyStartService(file.absolutePath, tun.fd)) {
            "HevSocks5Tunnel 启动失败，请检查节点地址、端口和认证信息"
        }
        started = true
    }

    @Synchronized
    fun stop() {
        if (started) {
            TProxyService.TProxyStopService()
            started = false
        }
        configFile?.delete()
        configFile = null
    }

    private fun yamlQuote(value: String): String = value.replace("'", "''")
}
