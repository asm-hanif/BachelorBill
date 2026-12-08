package com.google.firebase.firestore

import fake.Cloud
import shim.Ctx

class Task<T> {
    private var done = false; private var err: Exception? = null
    private val ok = ArrayList<(T?) -> Unit>(); private val bad = ArrayList<(Exception) -> Unit>()
    fun addOnSuccessListener(l: (T?) -> Unit): Task<T> { synchronized(this) { if (done && err == null) l(null) else if (!done) ok.add(l) }; return this }
    fun addOnFailureListener(l: (Exception) -> Unit): Task<T> { synchronized(this) { if (done && err != null) l(err!!) else if (!done) bad.add(l) }; return this }
    fun complete(code: String?) {
        val (a, b) = synchronized(this) { done = true; err = code?.let { FirebaseFirestoreException(it, FirebaseFirestoreException.Code.valueOf(it)) }; ok.toList() to bad.toList() }
        if (err == null) a.forEach { it(null) } else b.forEach { it(err!!) }
    }
}

class FirebaseFirestoreException(msg: String, val code: Code) : Exception(msg) {
    enum class Code { PERMISSION_DENIED, UNAVAILABLE }
}
enum class MetadataChanges { EXCLUDE, INCLUDE }
fun interface ListenerRegistration { fun remove() }
fun interface EventListener<T> { fun onEvent(value: T?, error: FirebaseFirestoreException?) }

class SnapshotMetadata(val isFromCache: Boolean, private val pending: Boolean) { fun hasPendingWrites() = pending }
class DocumentSnapshot(val id: String, private val data: Map<String, Any?>) {
    fun getString(f: String): String? = data[f] as? String
    fun getLong(f: String): Long? = (data[f] as? Number)?.toLong()
}
class DocumentChange(val type: Type, val document: DocumentSnapshot) { enum class Type { ADDED, MODIFIED, REMOVED } }
class QuerySnapshot(val documents: List<DocumentSnapshot>, val documentChanges: List<DocumentChange>, val metadata: SnapshotMetadata) {
    fun size() = documents.size
}

class DocumentReference(private val path: String) {
    fun collection(name: String) = CollectionReference("$path/$name")
    fun set(data: Map<String, Any?>): Task<Void> = write(data)
    fun delete(): Task<Void> = write(null)
    private fun write(data: Map<String, Any?>?): Task<Void> {
        val t = Task<Void>()
        Cloud.write(Cloud.dev(Ctx.devId), path, data) { t.complete(it) }
        return t
    }
}

class CollectionReference(private val path: String) {
    fun document(id: String) = DocumentReference("$path/$id")
    fun addSnapshotListener(l: EventListener<QuerySnapshot>): ListenerRegistration = addSnapshotListener(MetadataChanges.EXCLUDE, l)
    fun addSnapshotListener(mc: MetadataChanges, l: EventListener<QuerySnapshot>): ListenerRegistration {
        val remove = Cloud.listen(Cloud.dev(Ctx.devId), path) { s ->
            if (s.error != null) l.onEvent(null, FirebaseFirestoreException(s.error!!, FirebaseFirestoreException.Code.PERMISSION_DENIED))
            else {
                val docs = s.docs.map { DocumentSnapshot(it.key, it.value) }
                val ch = s.changes.map { DocumentChange(DocumentChange.Type.valueOf(it.first), DocumentSnapshot(it.second, it.third)) }
                l.onEvent(QuerySnapshot(docs, ch, SnapshotMetadata(s.fromCache, s.pending)), null)
            }
        }
        return ListenerRegistration { remove() }
    }
}

class FirebaseFirestore private constructor() {
    fun collection(name: String) = CollectionReference(name)
    companion object { private val inst = FirebaseFirestore(); @JvmStatic fun getInstance() = inst }
}
