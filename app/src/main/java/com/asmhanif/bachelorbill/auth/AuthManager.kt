package com.asmhanif.bachelorbill.auth

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest

object AuthManager {
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    val currentUser: FirebaseUser? get() = auth.currentUser
    val isLoggedIn: Boolean get() = currentUser != null

    fun getDisplayName(): String = currentUser?.displayName?.takeIf { it.isNotBlank() }
        ?: currentUser?.email?.substringBefore("@")
        ?: "Member"

    fun getEmailOrPhone(): String = currentUser?.email ?: currentUser?.phoneNumber ?: "No email/phone"

    fun signUp(
        emailOrPhone: String,
        pass: String,
        name: String,
        onSuccess: (FirebaseUser) -> Unit,
        onError: (String) -> Unit
    ) {
        val trimmed = emailOrPhone.trim()
        val email = if (trimmed.contains("@")) trimmed else "$trimmed@bachelorbill.app"
        if (pass.length < 6) {
            onError("Password must be at least 6 characters long")
            return
        }
        auth.createUserWithEmailAndPassword(email, pass)
            .addOnSuccessListener { res ->
                val user = res.user
                if (user != null && name.isNotBlank()) {
                    val profileUpdates = UserProfileChangeRequest.Builder()
                        .setDisplayName(name.trim())
                        .build()
                    user.updateProfile(profileUpdates).addOnCompleteListener {
                        onSuccess(user)
                    }
                } else if (user != null) {
                    onSuccess(user)
                } else {
                    onError("Failed to create account")
                }
            }
            .addOnFailureListener {
                onError(it.localizedMessage ?: "Account creation failed")
            }
    }

    fun login(
        emailOrPhone: String,
        pass: String,
        onSuccess: (FirebaseUser) -> Unit,
        onError: (String) -> Unit
    ) {
        val trimmed = emailOrPhone.trim()
        val email = if (trimmed.contains("@")) trimmed else "$trimmed@bachelorbill.app"
        if (pass.length < 6) {
            onError("Password must be at least 6 characters long")
            return
        }
        auth.signInWithEmailAndPassword(email, pass)
            .addOnSuccessListener { res ->
                res.user?.let(onSuccess) ?: onError("Login failed")
            }
            .addOnFailureListener {
                onError(it.localizedMessage ?: "Invalid credentials")
            }
    }

    fun forgotPassword(
        emailOrPhone: String,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val trimmed = emailOrPhone.trim()
        val email = if (trimmed.contains("@")) trimmed else "$trimmed@bachelorbill.app"
        if (email.isBlank()) {
            onError("Please enter your registered email address")
            return
        }
        auth.sendPasswordResetEmail(email)
            .addOnSuccessListener {
                onSuccess("Password reset email sent! Check your inbox to reset your password.")
            }
            .addOnFailureListener {
                onError(it.localizedMessage ?: "Failed to send reset email")
            }
    }

    fun updateDisplayName(
        newName: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val user = currentUser ?: return onError("Not logged in")
        val profileUpdates = UserProfileChangeRequest.Builder()
            .setDisplayName(newName.trim())
            .build()
        user.updateProfile(profileUpdates)
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { onError(it.localizedMessage ?: "Failed to update profile") }
    }

    fun signOut() {
        auth.signOut()
    }
}
