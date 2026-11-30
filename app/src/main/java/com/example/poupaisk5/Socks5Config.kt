package com.example.poupaisk5

data class Socks5Config(val host: String, val port: Int, val username: String = "", val password: String = "") {
    fun validate(): String? {
        if (host.isBlank()) return "请输入服务器 IP 或域名"
        if (host.any { it.isWhitespace() }) return "服务器地址不能包含空格"
        if (port !in 1..65535) return "端口必须在 1–65535 之间"
        if (username.isBlank() != password.isBlank()) return "用户名和密码必须同时填写；公开免费节点通常不需要认证"
        return null
    }
}
