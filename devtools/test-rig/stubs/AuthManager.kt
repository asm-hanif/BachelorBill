package com.asmhanif.bachelorbill.auth
import com.google.firebase.auth.FirebaseAuth
object AuthManager {
    val uid: String? get() = FirebaseAuth.getInstance().currentUser?.uid
    fun getDisplayName(): String = FirebaseAuth.getInstance().currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "Member"
}
