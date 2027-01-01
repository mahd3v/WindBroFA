package com.windbro.fa

import java.net.Inet4Address
import java.net.InetAddress
import org.json.JSONArray
import org.json.JSONObject

/*
 * Builds the sing-box configuration for one Windscribe location.
 *
 * Windscribe's servers accept an HTTPS proxy connection on port 443, so each
 * host becomes an "http" outbound wrapped in TLS. When a location has several
 * hosts they sit behind a urltest group, which keeps probing them and always
 * routes through the fastest reachable one — that is the automatic
 * port/protocol/host selection, no manual switching needed.
 *
 * Hostnames are resolved to IPv4 addresses before the tunnel starts, while
 * the device still has plain internet access.
 */

private fun jsonObject(vararg pairs: Pair<String, Any>): JSONObject =
    JSONObject().apply { pairs.forEach { (key, value) -> put(key, value) } }

private fun jsonArray(vararg items: Any): JSONArray = JSONArray(items.toList())

fun buildTunnelConfig(hostnames: List<String>, credentials: TunnelCredentials, port: Int = 443): JSONObject {
    val endpoints = hostnames.mapNotNull { hostname ->
        val address = runCatching {
            InetAddress.getAllByName(hostname)
                .firstOrNull { it is Inet4Address }
                ?.hostAddress
        }.getOrNull()
        address?.let { hostname to it }
    }
    require(endpoints.isNotEmpty()) {
        "هیچ سروری برای این موقعیت پیدا نشد؛ یک سرور دیگر را امتحان کن."
    }

    val outboundTags = endpoints.indices.map { index ->
        if (endpoints.size == 1) PROXY_TAG else "windscribe-${index + 1}"
    }

    val outbounds = JSONArray()
    endpoints.forEachIndexed { index, (hostname, ip) ->
        outbounds.put(
            jsonObject(
                "type" to "http",
                "tag" to outboundTags[index],
                "server" to ip,
                "server_port" to port,
                "username" to credentials.username,
                "password" to credentials.password,
                "tls" to jsonObject("enabled" to true, "server_name" to hostname),
                "connect_timeout" to "8s",
            ),
        )
    }
    if (endpoints.size > 1) {
        outbounds.put(
            jsonObject(
                "type" to "urltest",
                "tag" to PROXY_TAG,
                "outbounds" to JSONArray(outboundTags),
                "url" to "https://www.gstatic.com/generate_204",
                "interval" to "3m",
                "tolerance" to 300,
                "interrupt_exist_connections" to false,
            ),
        )
    }
    outbounds.put(jsonObject("type" to "direct", "tag" to "direct"))

    // The proxy hosts themselves must resolve through the tunnel DNS rules
    // below, otherwise the engine would try to look them up in a loop.
    val proxyDomains = endpoints
        .map { (hostname, _) -> hostname.split(".").takeLast(2).joinToString(".") }
        .distinct()

    return jsonObject(
        "log" to jsonObject("level" to "info", "output" to "windbro.log"),
        "dns" to jsonObject(
            "servers" to jsonArray(
                jsonObject(
                    "type" to "https",
                    "tag" to "dns-tunnel",
                    "server" to "1.1.1.1",
                    "detour" to PROXY_TAG,
                ),
                jsonObject(
                    "type" to "fakeip",
                    "tag" to "dns-fake",
                    "inet4_range" to "198.18.0.0/15",
                ),
            ),
            "rules" to jsonArray(
                jsonObject(
                    "query_type" to jsonArray("AAAA"),
                    "action" to "predefined",
                    "rcode" to "NOERROR",
                ),
                jsonObject(
                    "domain_suffix" to JSONArray(proxyDomains),
                    "action" to "route",
                    "server" to "dns-tunnel",
                ),
                jsonObject(
                    "query_type" to jsonArray("A"),
                    "action" to "route",
                    "server" to "dns-fake",
                    "rewrite_ttl" to 60,
                ),
            ),
            "final" to "dns-tunnel",
            "strategy" to "ipv4_only",
        ),
        "inbounds" to jsonArray(
            jsonObject(
                "type" to "socks",
                "tag" to "socks-in",
                "listen" to "127.0.0.1",
                "listen_port" to VERIFY_SOCKS_PORT,
            ),
            jsonObject(
                "type" to "tun",
                "tag" to "tun-in",
                "address" to jsonArray("172.19.0.1/30", "fdfe:dcba:9876::1/126"),
                "mtu" to 1400,
                "auto_route" to true,
                "strict_route" to true,
                "stack" to "gvisor",
            ),
        ),
        "outbounds" to outbounds,
        "route" to jsonObject(
            "rules" to jsonArray(
                jsonObject("action" to "sniff"),
                jsonObject("protocol" to "dns", "action" to "hijack-dns"),
                jsonObject("port" to 53, "action" to "hijack-dns"),
                jsonObject("ip_is_private" to true, "action" to "route", "outbound" to "direct"),
                // The HTTPS proxy cannot carry UDP; reject it fast instead of hanging.
                jsonObject("network" to "udp", "action" to "reject"),
            ),
            "final" to PROXY_TAG,
            "auto_detect_interface" to false,
            "default_domain_resolver" to "dns-tunnel",
        ),
        "experimental" to jsonObject(
            "cache_file" to jsonObject("enabled" to true, "store_fakeip" to true),
        ),
    )
}

private const val PROXY_TAG = "proxy"

/** Local SOCKS inbound used only to verify real connectivity through the tunnel. */
const val VERIFY_SOCKS_PORT = 20808

/** Shared DNS/TUN/route shell; [endpoint] becomes the final outbound. */
private fun tunnelShell(endpoint: JSONObject, dnsServer: String): JSONObject {
    return jsonObject(
        "log" to jsonObject("level" to "info", "output" to "windbro.log"),
        "dns" to jsonObject(
            "servers" to jsonArray(
                jsonObject(
                    "type" to "udp",
                    "tag" to "dns-tunnel",
                    "server" to dnsServer,
                    "detour" to PROXY_TAG,
                ),
                jsonObject(
                    "type" to "fakeip",
                    "tag" to "dns-fake",
                    "inet4_range" to "198.18.0.0/15",
                ),
            ),
            "rules" to jsonArray(
                jsonObject(
                    "query_type" to jsonArray("AAAA"),
                    "action" to "predefined",
                    "rcode" to "NOERROR",
                ),
                jsonObject(
                    "query_type" to jsonArray("A"),
                    "action" to "route",
                    "server" to "dns-fake",
                    "rewrite_ttl" to 60,
                ),
            ),
            "final" to "dns-tunnel",
            "strategy" to "ipv4_only",
        ),
        "inbounds" to jsonArray(
            jsonObject(
                "type" to "socks",
                "tag" to "socks-in",
                "listen" to "127.0.0.1",
                "listen_port" to VERIFY_SOCKS_PORT,
            ),
            jsonObject(
                "type" to "tun",
                "tag" to "tun-in",
                "address" to jsonArray("172.19.0.1/30", "fdfe:dcba:9876::1/126"),
                "mtu" to 1400,
                "auto_route" to true,
                "strict_route" to true,
                "stack" to "gvisor",
            ),
        ),
        "endpoints" to jsonArray(endpoint),
        "outbounds" to jsonArray(jsonObject("type" to "direct", "tag" to "direct")),
        "route" to jsonObject(
            "rules" to jsonArray(
                jsonObject("action" to "sniff"),
                jsonObject("protocol" to "dns", "action" to "hijack-dns"),
                jsonObject("port" to 53, "action" to "hijack-dns"),
                jsonObject("ip_is_private" to true, "action" to "route", "outbound" to "direct"),
            ),
            "final" to PROXY_TAG,
            "auto_detect_interface" to false,
            "default_domain_resolver" to "dns-tunnel",
        ),
        "experimental" to jsonObject(
            "cache_file" to jsonObject("enabled" to true, "store_fakeip" to true),
        ),
    )
}

/**
 * WireGuard on UDP 443, the official apps' default protocol. Carries UDP,
 * unlike the HTTPS proxy mode.
 */
fun buildWireGuardConfig(
    server: ServerLocation,
    privateKey: String,
    registration: WgRegistration,
    port: Int = 443,
): JSONObject {
    require(server.wgPubkey.isNotEmpty()) { "این سرور WireGuard ندارد؛ سرور دیگری را امتحان کن." }
    val publicKey = WireGuardKeys.publicKey(privateKey)
    val address = WireGuardKeys.tunnelAddress(publicKey, registration.hashedCidr)
    val endpointIp = server.nodes.firstOrNull { it.ip3.isNotEmpty() }?.ip3
        ?: resolveIpv4(server.wgEndpoint)
        ?: throw IllegalStateException("آدرس سرور WireGuard پیدا نشد")
    val peer = jsonObject(
        "address" to endpointIp,
        "port" to port,
        "public_key" to server.wgPubkey,
        "allowed_ips" to jsonArray("0.0.0.0/0"),
        "persistent_keepalive_interval" to 25,
    )
    if (registration.presharedKey.isNotEmpty()) {
        peer.put("pre_shared_key", registration.presharedKey)
    }
    val endpoint = jsonObject(
        "type" to "wireguard",
        "tag" to PROXY_TAG,
        "mtu" to 1280,
        "address" to jsonArray(address),
        "private_key" to privateKey,
        "peers" to jsonArray(peer),
    )
    return tunnelShell(endpoint, dnsServer = "10.255.255.1")
}

/**
 * OpenVPN (UDP or TCP on 443) using the account's OpenVPN credentials and
 * the CA / tls-auth key from Windscribe's server template.
 */
fun buildOpenVpnConfig(
    server: ServerLocation,
    credentials: TunnelCredentials,
    template: String,
    udp: Boolean,
    port: Int = 443,
): JSONObject {
    val serverIp = server.nodes.firstOrNull { it.ip2.isNotEmpty() }?.ip2
        ?: resolveIpv4(server.ovpnHostname)
        ?: throw IllegalStateException("آدرس سرور OpenVPN پیدا نشد")
    val ca = extractBlock(template, "ca")
        ?: throw IllegalStateException("گواهی سرور OpenVPN دریافت نشد")
    val tls = jsonObject(
        "certificate" to ca,
        "server_name" to server.ovpnHostname,
        "server_name_type" to "name",
    )
    val tlsAuth = extractBlock(template, "tls-auth")
    val tlsCrypt = extractBlock(template, "tls-crypt")
    when {
        tlsAuth != null -> tls.put(
            "control_wrap",
            jsonObject(
                "type" to "tls_auth",
                "key" to tlsAuth,
                "direction" to "client",
            ),
        )
        tlsCrypt != null -> tls.put(
            "control_wrap",
            jsonObject("type" to "tls_crypt", "key" to tlsCrypt),
        )
    }
    val endpoint = jsonObject(
        "type" to "openvpn-client",
        "tag" to PROXY_TAG,
        "mode" to "tls",
        "server" to serverIp,
        "server_port" to port,
        "network" to if (udp) "udp" else "tcp",
        "username" to credentials.username,
        "password" to credentials.password,
        "tls" to tls,
        "data_ciphers" to jsonArray("AES-256-GCM", "AES-128-GCM", "CHACHA20-POLY1305"),
        "auth" to "SHA512",
    )
    return tunnelShell(endpoint, dnsServer = "10.255.255.1")
}

private fun resolveIpv4(hostname: String): String? {
    if (hostname.isEmpty()) return null
    return runCatching {
        InetAddress.getAllByName(hostname)
            .firstOrNull { it is Inet4Address }
            ?.hostAddress
    }.getOrNull()
}

private fun extractBlock(template: String, tag: String): String? {
    val start = template.indexOf("<$tag>")
    val end = template.indexOf("</$tag>")
    if (start < 0 || end < 0 || end <= start) return null
    return template.substring(start + tag.length + 2, end).trim()
}
