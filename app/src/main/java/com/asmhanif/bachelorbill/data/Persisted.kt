package com.asmhanif.bachelorbill.data

import com.asmhanif.bachelorbill.core.EntityReader
import com.asmhanif.bachelorbill.core.Expense
import com.asmhanif.bachelorbill.core.Member
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class PersistedGroup(
    /** The join code (= group secret). Stored only in this app's private storage. */
    val code: String,
    /** My active member id in this group. null while waiting for initial join. */
    val memberId: String? = null,
    val name: String = "",
    /** List of all member IDs claimed/managed on this device for account switching. */
    val claimedMemberIds: List<String> = emptyList(),
)

const val DEFAULT_RELAY_URL = "wss://relay.bachelorbill.app"

@Serializable
data class PersistedMeta(
    val deviceId: String = "",
    val myName: String = "",
    val groups: List<PersistedGroup> = emptyList(),
    val active: String? = null,
    val relayUrl: String = DEFAULT_RELAY_URL,
    val background: Boolean = true,
    val notified: List<String> = emptyList(),
)

object JsonReader : EntityReader {
    override fun member(json: String): Member? =
        runCatching { AppJson.decodeFromString<Member>(json) }.getOrNull()

    override fun expenseOwner(json: String): String? =
        runCatching { AppJson.decodeFromString<Expense>(json).addedBy }.getOrNull()
}
