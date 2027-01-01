package com.windbro.fa

import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress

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

fun buildTunnelConfig(hostnames: List<String>, credentials: TunnelCredentials): JSONObject {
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
                "server_port" to 443,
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
