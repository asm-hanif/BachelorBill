package com.asmhanif.bachelorbill.auth

import android.os.Handler
import android.os.Looper
import android.util.Patterns
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

object AuthManager {
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    val currentUser: FirebaseUser? get() = auth.currentUser
    val isLoggedIn: Boolean get() = currentUser != null
    val uid: String? get() = currentUser?.uid

    /** Emits the signed-in user now and whenever the user signs in, out, or the account disappears. */
    val userFlow: Flow<FirebaseUser?> = callbackFlow {
        val l = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(l)
        awaitClose { auth.removeAuthStateListener(l) }
    }

    fun getDisplayName(): String = currentUser?.displayName?.takeIf { it.isNotBlank() }
        ?: currentUser?.email?.substringBefore("@")
        ?: "Member"

    fun getEmailOrPhone(): String = currentUser?.email ?: currentUser?.phoneNumber ?: "No email/phone"

    fun formatEmail(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.contains("@")) {
            trimmed.lowercase()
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
        if (!emailOrPhone.contains("@")) {
            onError("Password reset needs a real email address. Accounts made with a phone number cannot receive reset emails.")
            return
        }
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

    /**
     * Signs out, but first gives changes that are still being sent to the cloud (for example a join request that
     * was created a second ago) up to 6 seconds to arrive. Whatever has not arrived stays on the phone and is sent
     * the next time this account logs in.
     */
    fun signOutSafely() {
        var done = false
        val finish = { if (!done) { done = true; auth.signOut() } }
        FirebaseFirestore.getInstance().waitForPendingWrites().addOnCompleteListener { finish() }
        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 6000)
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
            msg.contains("network", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) || msg.contains("unreachable", ignoreCase = true) ->
                "No internet connection. Please check your connection and try again."
            msg.contains("TOO_MANY", ignoreCase = true) || msg.contains("blocked all requests", ignoreCase = true) ->
                "Too many attempts. Please wait a few minutes and try again."
            msg.contains("USER_NOT_FOUND", ignoreCase = true) || msg.contains("no user record", ignoreCase = true) ->
                "No account found with this email. Please switch to 'Sign Up' to create an account."
            else -> msg
        }
    }
}
