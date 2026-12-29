package tech.xvanturing.freeproxy.browser

import kotlinx.serialization.Serializable

@Serializable
data class Userscript(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String = "1.0",
    val matches: List<String> = listOf("*"),
    val excludes: List<String> = emptyList(),
    val runAt: String = "document-end",
    val code: String,
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    val namespace: String = "",
    val author: String = "",
    val grants: List<String> = emptyList(),
    val noFrames: Boolean = false,
    val rawMeta: String = "",
)

data class ParsedUserscriptMeta(
    val name: String?,
    val description: String,
    val version: String,
    val matches: List<String>,
    val excludes: List<String>,
    val runAt: String,
    val namespace: String = "",
    val author: String = "",
    val grants: List<String> = emptyList(),
    val noFrames: Boolean = false,
    val rawMeta: String = "",
)
