package com.example.poupaisk5

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class FreeNode(val host: String, val port: Int, val region: String)

class NodeRepository(context: Context) {
    private val prefs = context.getSharedPreferences("sk5_nodes", Context.MODE_PRIVATE)
    private val alias = "poupai_sk5_node_key"

    fun save(config: Socks5Config) {
        prefs.edit().putString("host", config.host).putInt("port", config.port)
            .putString("username", encrypt(config.username)).putString("password", encrypt(config.password)).apply()
    }

    fun load(): Socks5Config? {
        val host = prefs.getString("host", null) ?: return null
        return Socks5Config(host, prefs.getInt("port", 1080), decrypt(prefs.getString("username", null)), decrypt(prefs.getString("password", null)))
    }

    fun fetchFreeNodes(region: String): List<FreeNode> {
        val (url, label) = when (region) {
            "中国大陆" -> "https://raw.githubusercontent.com/HankNovic/ProxyClean/refs/heads/main/SOCKS5.txt" to region
            "香港" -> "https://proxio.io/download?type=socks5&country=Hong%20Kong&limit=100" to region
            "澳门" -> "https://proxio.io/download?type=socks5&country=Macao&limit=100" to region
            "台湾" -> "https://proxio.io/download?type=socks5&country=Taiwan&limit=100" to region
            "新加坡" -> "https://proxio.io/download?type=socks5&country=Singapore&limit=100" to region
            else -> "https://proxio.io/download?type=socks5&country=Japan&limit=100" to "日本"
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PouPaiSK5/0.3")
        }
        try {
            if (connection.responseCode !in 200..299) error("节点源暂时无法访问（HTTP ${connection.responseCode}）")
            val text = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
            return text.lineSequence().mapNotNull { line ->
                val candidate = line.trim().removePrefix("socks5://").substringBefore('#')
                val match = Regex("^([0-9]{1,3}(?:\\.[0-9]{1,3}){3}):([0-9]{1,5})$").matchEntire(candidate) ?: return@mapNotNull null
                val host = match.groupValues[1]
                val port = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                if (host.split('.').any { (it.toIntOrNull() ?: -1) !in 0..255 } || port !in 1..65535) return@mapNotNull null
                FreeNode(host, port, label)
            }.distinctBy { "${it.host}:${it.port}" }.take(100).toList()
        } finally {
            connection.disconnect()
        }
    }

    /** Full unauthenticated SOCKS5 handshake and CONNECT probe; returns latency or null. */
    fun probe(node: FreeNode): Long? {
        val start = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(node.host, node.port), 3500)
                socket.soTimeout = 3500
                val out = socket.getOutputStream()
                val input = socket.getInputStream()
                out.write(byteArrayOf(5, 1, 0))
                out.flush()
                val greeting = ByteArray(2)
                readFully(input, greeting)
                if (greeting[0].toInt() != 5 || greeting[1].toInt() != 0) return null
                out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0x01, 0xBB.toByte()))
                out.flush()
                val reply = ByteArray(4)
                readFully(input, reply)
                if (reply[0].toInt() != 5 || reply[1].toInt() != 0) return null
                val addressLength = when (reply[3].toInt() and 0xff) {
                    1 -> 4
                    4 -> 16
                    3 -> {
                        val length = input.read()
                        if (length < 0) return null
                        length
                    }
                    else -> return null
                }
                val tail = ByteArray(addressLength + 2)
                readFully(input, tail)
                ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readFully(input: java.io.InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val count = input.read(target, offset, target.size - offset)
            if (count < 0) throw java.io.EOFException("SOCKS5 响应不完整")
            offset += count
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        return runCatching {
            val raw = Base64.decode(value, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return gen.generateKey()
    }
}
