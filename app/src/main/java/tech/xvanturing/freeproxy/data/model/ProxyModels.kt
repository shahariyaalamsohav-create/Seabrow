package tech.xvanturing.freeproxy.data.model

import kotlinx.serialization.Serializable

/** 上游代理协议。 */
@Serializable
enum class ProxyType {
    SOCKS5,
    HTTP,
    ;

    val displayName: String
        get() = when (this) {
            SOCKS5 -> "SOCKS5"
            HTTP -> "HTTP CONNECT"
        }
}

/** DNS 查询的走向。 */
@Serializable
enum class DnsMode {
    /** 经代理解析：隐私更好，代理看得到你查了什么，本地网络看不到。 */
    PROXY,

    /** 本地直连解析：更快，但查询对所在网络可见。 */
    DIRECT,
}

/** 一条代理配置。密码以明文存放在应用私有目录，并已排除出云备份。 */
@Serializable
data class ProxyProfile(
    val id: String,
    val name: String,
    val type: ProxyType = ProxyType.SOCKS5,
    val host: String = "",
    val port: Int = 1080,
    val username: String = "",
    val password: String = "",
    val dnsMode: DnsMode = DnsMode.PROXY,
) {
    val requiresAuth: Boolean get() = username.isNotEmpty()

    val summary: String get() = "${type.displayName}  ·  $host:$port"
}

/** 分应用代理模式。 */
@Serializable
enum class AppRoutingMode {
    /** 所有应用都进入隧道。 */
    ALL,

    /** 仅名单内的应用进入隧道（VpnService.addAllowedApplication）。 */
    ALLOW,

    /** 名单内的应用绕过隧道（VpnService.addDisallowedApplication）。 */
    DISALLOW,
}

/** 主题模式。 */
@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/** 全局设置。 */
@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val dnsServer: String = "1.1.1.1",
    val mtu: Int = 1500,
    val enableIpv6: Boolean = false,
    val bypassLan: Boolean = true,
    val autoStart: Boolean = false,
    /** 底层网络断开时自动停止隧道，避免连接长时间挂死。 */
    val stopOnNetworkLoss: Boolean = false,
    val routingMode: AppRoutingMode = AppRoutingMode.ALL,
    /** 参与分应用规则的包名集合，含义随 [routingMode] 变化。 */
    val selectedApps: Set<String> = emptySet(),
    /** DNS 拦截总开关：命中规则的查询直接由隧道伪造应答，不再转发。 */
    val dnsBlockEnabled: Boolean = false,
    /** 这些应用的全部 DNS 查询都被拦截（包名集合）。 */
    val dnsBlockApps: Set<String> = emptySet(),
    /** 域名拦截名单：example.com 含其子域，*.example.com 仅子域。 */
    val dnsBlockDomains: Set<String> = emptySet(),
    /** 域名规则的来源应用（规范化域名 → 包名）：从日志添加时记录，手动/导入添加无来源。 */
    val dnsBlockDomainSources: Map<String, String> = emptyMap(),
    /** 伪造应答返回的 IPv4 地址。 */
    val dnsBlockResponseIp: String = "127.0.0.1",
    /** 是否显示悬浮快捷开关按钮。 */
    val floatingButtonEnabled: Boolean = false,
    /** 定时循环：首次自动连接前的延迟秒数（0 表示立即连接）。 */
    val timerInitialDelaySeconds: Int = 5,
    /** 定时循环：每次保持连接的秒数，到期后自动断开。 */
    val timerConnectDurationSeconds: Int = 30,
    /** 定时循环：断开后等待重新连接的秒数。 */
    val timerDisconnectDurationSeconds: Int = 10,
    /** 定时循环：是否持续循环连接与断开。 */
    val timerLoopEnabled: Boolean = true,
    /** 是否启用与代理定时循环同步的自动点击器。 */
    val autoClickerEnabled: Boolean = false,
    /** 代理自动连接前多少秒开始自动点击（0 表示连接瞬间开始）。 */
    val clickLeadBeforeConnectSeconds: Int = 3,
    /** 每次自动点击持续多少秒。 */
    val clickDurationSeconds: Int = 10,
    /** 自动点击间隔（毫秒）。 */
    val clickIntervalMs: Int = 300,
    /** 第 1 轮自动点击结束后，后续循环提前（负数）或推迟（正数）多少秒开始。 */
    val nextLoopClickShiftSeconds: Int = 0,
    /** 自动点击是否循环（开启：点完最后一个回到 1 继续；关闭：按顺序点完 1..N 后停止）。 */
    val clickAutoLoopEnabled: Boolean = true,
    /** Route only the embedded browser WebView through the proxy (other SRA features stay direct). */
    val browserOnlyProxy: Boolean = false,
)

/** 应用列表条目（运行时从 PackageManager 读取，不做持久化）。 */
data class AppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
)
