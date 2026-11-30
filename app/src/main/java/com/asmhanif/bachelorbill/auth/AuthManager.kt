package com.asmhanif.bachelorbill.auth

import android.util.Patterns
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

    fun formatEmail(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.contains("@")) {
            trimmed
        } else {
            val cleanPhone = trimmed.filter { it.isDigit() || it == '+' }
            "user_$cleanPhone@bachelorbill.app"
        }
    }

    fun isValidEmail(email: String): Boolean {
        return Patterns.EMAIL_ADDRESS.matcher(email).matches()
    }

    fun signUp(
        emailOrPhone: String,
        pass: String,
        name: String,
        onSuccess: (FirebaseUser) -> Unit,
        onError: (String) -> Unit
    ) {
        val email = formatEmail(emailOrPhone)
        if (!isValidEmail(email)) {
            onError("Please enter a valid email address (e.g. name@example.com)")
            return
        }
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
            .addOnFailureListener { e ->
                onError(parseAuthError(e))
            }
    }

    fun login(
        emailOrPhone: String,
        pass: String,
        onSuccess: (FirebaseUser) -> Unit,
        onError: (String) -> Unit
    ) {
        val email = formatEmail(emailOrPhone)
        if (!isValidEmail(email)) {
            onError("Please enter a valid email address (e.g. name@example.com)")
            return
        }
        if (pass.length < 6) {
            onError("Password must be at least 6 characters long")
            return
        }
        auth.signInWithEmailAndPassword(email, pass)
            .addOnSuccessListener { res ->
                res.user?.let(onSuccess) ?: onError("Login failed")
            }
            .addOnFailureListener { e ->
                onError(parseAuthError(e))
            }
    }

    fun forgotPassword(
        emailOrPhone: String,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val email = formatEmail(emailOrPhone)
        if (!isValidEmail(email)) {
            onError("Please enter a valid registered email address")
            return
        }
        auth.sendPasswordResetEmail(email)
            .addOnSuccessListener {
                onSuccess("Password reset email sent to $email! Check your inbox to reset your password.")
            }
            .addOnFailureListener { e ->
                onError(parseAuthError(e))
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
            .addOnFailureListener { e -> onError(parseAuthError(e)) }
    }

    fun signOut() {
        auth.signOut()
    }

    private fun parseAuthError(e: Exception): String {
        val msg = e.localizedMessage ?: e.message ?: "Authentication error"
        return when {
            msg.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true) || msg.contains("configuration not found", ignoreCase = true) ->
                "Firebase Email/Password Authentication is not enabled in your Firebase Console.\n\nTo fix this: Go to Firebase Console (project bachelorbill-18257) -> Authentication -> Sign-in method -> Click 'Email/Password' -> Enable -> Save."
            msg.contains("EMAIL_EXISTS", ignoreCase = true) || msg.contains("already in use", ignoreCase = true) ->
                "An account with this email already exists. Please switch to the 'Log In' tab to log in."
            msg.contains("INVALID_EMAIL", ignoreCase = true) || msg.contains("badly formatted", ignoreCase = true) ->
                "Please enter a valid email address (e.g. name@example.com)."
            msg.contains("WRONG_PASSWORD", ignoreCase = true) || msg.contains("INVALID_LOGIN_CREDENTIALS", ignoreCase = true) ->
                "Incorrect password or email. Please try again."
            msg.contains("USER_NOT_FOUND", ignoreCase = true) ->
                "No account found with this email. Please switch to 'Sign Up' to create an account."
            else -> msg
        }
    }
}
