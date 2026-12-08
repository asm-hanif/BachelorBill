package com.google.firebase.auth

import fake.Cloud
import shim.Ctx

class FirebaseUser(val uid: String, val displayName: String?, val email: String?)
class FirebaseAuth private constructor() {
    fun interface AuthStateListener { fun onAuthStateChanged(auth: FirebaseAuth) }
    private val d get() = Cloud.dev(Ctx.devId)
    val currentUser: FirebaseUser? get() = d.uid?.let { FirebaseUser(it, d.name, "$it@test") }
    fun addAuthStateListener(l: AuthStateListener) {
        val cb: (String?) -> Unit = { l.onAuthStateChanged(this) }
        synchronized(Cloud.lock) { d.authCbs.add(cb); listeners[l] = cb }
        d.main.execute { l.onAuthStateChanged(this) }
    }
    fun removeAuthStateListener(l: AuthStateListener) { synchronized(Cloud.lock) { listeners.remove(l)?.let { d.authCbs.remove(it) } } }
    private val listeners = HashMap<AuthStateListener, (String?) -> Unit>()
    companion object { private val inst = FirebaseAuth(); @JvmStatic fun getInstance() = inst }
}
