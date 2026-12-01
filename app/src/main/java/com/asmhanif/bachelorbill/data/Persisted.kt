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
    /** My member id in this group. null until I am part of the group (waiting for the first sync / name). */
    val memberId: String? = null,
    val name: String = "",
    /** Op origin id for this membership: unique, so sequence numbers can never collide with old ops. */
    val origin: String = "",
    /** The name typed when joining; pre-fills the join-request screen. */
    val joinName: String = "",
)

@Serializable
data class PersistedMeta(
    /** Firebase uid that owns the data on this phone. A different account signing in wipes it. */
    val ownerUid: String = "",
    val groups: List<PersistedGroup> = emptyList(),
    val active: String? = null,
    val background: Boolean = true,
    val notified: List<String> = emptyList(),
)

object JsonReader : EntityReader {
    override fun member(json: String): Member? =
        runCatching { AppJson.decodeFromString<Member>(json) }.getOrNull()

    override fun expenseOwner(json: String): String? =
        runCatching { AppJson.decodeFromString<Expense>(json).addedBy }.getOrNull()
}
