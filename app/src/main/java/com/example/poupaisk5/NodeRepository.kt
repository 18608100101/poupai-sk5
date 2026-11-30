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
import java.util.Locale
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class FreeNode(val host: String, val port: Int, val region: String)
data class IpDetails(val country: String, val region: String, val city: String, val isp: String, val timezone: String)

class NodeRepository(context: Context) {
    private val prefs = context.getSharedPreferences("sk5_nodes", Context.MODE_PRIVATE)
    private val alias = "poupai_sk5_node_key"
    private val cacheMaxAgeMs = 6L * 60L * 60L * 1000L

    fun save(config: Socks5Config) {
        prefs.edit().putString("host", config.host).putInt("port", config.port)
            .putString("username", encrypt(config.username)).putString("password", encrypt(config.password)).apply()
    }

    fun load(): Socks5Config? {
        val host = prefs.getString("host", null) ?: return null
        return Socks5Config(host, prefs.getInt("port", 1080), decrypt(prefs.getString("username", null)), decrypt(prefs.getString("password", null)))
    }

    /**
     * Public SOCKS5 feeds only. The source is refreshed every few minutes; the app
     * caches each region locally for at most six hours and falls back to stale cache
     * if the feed is temporarily unreachable.
     */
    fun fetchFreeNodes(region: String, forceRefresh: Boolean = false): List<FreeNode> {
        val cached = readCached(region)
        val fetchedAt = prefs.getLong(cacheTimeKey(region), 0L)
        if (!forceRefresh && cached.isNotEmpty() && System.currentTimeMillis() - fetchedAt < cacheMaxAgeMs) {
            return cached
        }

        val country = when (region) {
            "中国大陆" -> "China"
            "香港" -> "Hong Kong"
            "澳门" -> "Macao"
            "台湾" -> "Taiwan"
            "新加坡" -> "Singapore"
            else -> "Japan"
        }
        val encodedCountry = URLEncoder.encode(country, "UTF-8")
        val url = "https://proxio.io/download?type=socks5&country=$encodedCountry&limit=200"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PouPaiSK5/0.3")
        }
        try {
            if (connection.responseCode !in 200..299) error("节点源暂时无法访问（HTTP ${connection.responseCode}）")
            val text = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
            val fresh = text.lineSequence().mapNotNull { line ->
                val candidate = line.trim().removePrefix("socks5://").substringBefore('#')
                val match = Regex("^([0-9]{1,3}(?:\\.[0-9]{1,3}){3}):([0-9]{1,5})$").matchEntire(candidate) ?: return@mapNotNull null
                val host = match.groupValues[1]
                val port = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                if (host.split('.').any { (it.toIntOrNull() ?: -1) !in 0..255 } || port !in 1..65535) return@mapNotNull null
                if (host == "0.0.0.0" || host.startsWith("127.") || host.startsWith("169.254.") ||
                    host.startsWith("10.") || host.startsWith("192.168.") ||
                    host.startsWith("172.") && ((host.split('.')[1].toIntOrNull() ?: -1) in 16..31)) return@mapNotNull null
                FreeNode(host, port, region)
            }.distinctBy { "${it.host}:${it.port}" }.take(200).toList()

            if (fresh.isNotEmpty()) {
                prefs.edit()
                    .putString(cacheKey(region), fresh.joinToString("\n") { "${it.host}:${it.port}" })
                    .putLong(cacheTimeKey(region), System.currentTimeMillis())
                    .apply()
            }
            return fresh.ifEmpty { cached }
        } catch (t: Throwable) {
            if (cached.isNotEmpty()) return cached
            throw t
        } finally {
            connection.disconnect()
        }
    }

    private fun cacheKey(region: String) = "free_nodes_${region}"
    private fun cacheTimeKey(region: String) = "free_nodes_time_${region}"

    private fun readCached(region: String): List<FreeNode> =
        prefs.getString(cacheKey(region), null).orEmpty().lineSequence().mapNotNull { line ->
            val pieces = line.split(":")
            if (pieces.size != 2) return@mapNotNull null
            val port = pieces[1].toIntOrNull() ?: return@mapNotNull null
            if (port !in 1..65535) return@mapNotNull null
            FreeNode(pieces[0], port, region)
        }.toList()


    private fun translatePlace(value: String): String = when (value.trim().lowercase(Locale.ROOT)) {
        "hong kong" -> "香港"; "macau", "macao" -> "澳门"; "taiwan" -> "台湾"
        "singapore" -> "新加坡"; "tokyo" -> "东京"; "osaka" -> "大阪"; "kyoto" -> "京都"
        "shanghai" -> "上海"; "beijing" -> "北京"; "guangdong" -> "广东"; "shenzhen" -> "深圳"
        "guangzhou" -> "广州"; "zhejiang" -> "浙江"; "hangzhou" -> "杭州"; "jiangsu" -> "江苏"
        "chengdu" -> "成都"; "sichuan" -> "四川"; "new york" -> "纽约"; "california" -> "加利福尼亚"
        "los angeles" -> "洛杉矶"; "san francisco" -> "旧金山"; "seoul" -> "首尔"
        "frankfurt" -> "法兰克福"; "london" -> "伦敦"; "paris" -> "巴黎"; "amsterdam" -> "阿姆斯特丹"
        "mumbai" -> "孟买"; "bangkok" -> "曼谷"; "jakarta" -> "雅加达"; "kuala lumpur" -> "吉隆坡"
        else -> if (value.any { it.code > 127 }) value else "其他地区"
    }

    private fun translateIsp(value: String): String {
        val s = value.trim()
        val v = s.lowercase(Locale.ROOT)
        return when {
            "china telecom" in v || "chinanet" in v || "中国电信" in s -> "中国电信"
            "china unicom" in v || "unicom" in v || "中国联通" in s -> "中国联通"
            "china mobile" in v || "中国移动" in s -> "中国移动"
            "cernet" in v || "中国教育网" in s -> "中国教育网"
            "cloudflare" in v -> "Cloudflare 网络"
            "amazon" in v || "aws" == v -> "亚马逊云"
            "google" in v -> "谷歌网络"
            "microsoft" in v || "azure" in v -> "微软云"
            "alibaba" in v || "aliyun" in v -> "阿里云"
            "tencent" in v -> "腾讯云"
            "huawei" in v -> "华为云"
            "digitalocean" in v -> "DigitalOcean 云"
            "hetzner" in v -> "Hetzner 云"
            "ovh" in v -> "OVH 云"
            "comcast" in v -> "康卡斯特"
            "at&t" in v -> "美国 AT&T"
            "verizon" in v -> "美国威瑞森"
            "t-mobile" in v -> "T-Mobile"
            s.any { it.code > 127 } -> s
            else -> "其他运营商"
        }
    }

    /** Resolve the public IP's approximate geo and network provider using HTTPS. */
    fun lookupIpDetails(ip: String): IpDetails? {
        val connection = (URL("https://ipwho.is/$ip").openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 6000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PouPaiSK5/0.5")
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = org.json.JSONObject(body)
            if (!json.optBoolean("success", false)) return null
            val network = json.optJSONObject("connection")
            val timezone = json.optJSONObject("timezone")
            IpDetails(
                country = json.optString("country_code").takeIf { it.isNotBlank() }?.let { Locale("", it).getDisplayCountry(Locale.SIMPLIFIED_CHINESE) }?.ifBlank { json.optString("country", "") } ?: json.optString("country", ""),
                region = translatePlace(json.optString("region", "")),
                city = translatePlace(json.optString("city", "")),
                isp = translateIsp(network?.optString("isp", "").orEmpty().ifBlank { network?.optString("org", "").orEmpty() }),
                timezone = timezone?.optString("id", "").orEmpty()
            )
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Full unauthenticated SOCKS5 CONNECT probe; returns latency or null. */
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
