package com.asmhanif.bachelorbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.auth.AuthManager
import com.google.firebase.auth.FirebaseUser

@Composable
fun AuthScreen(
    onAuthSuccess: (FirebaseUser) -> Unit
) {
    var isLoginTab by rememberSaveable { mutableStateOf(true) }
    var emailOrPhone by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var passVisible by rememberSaveable { mutableStateOf(false) }

    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var infoMsg by remember { mutableStateOf<String?>(null) }
    var showForgotPassword by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppLogo(90.dp)
        Text(
            "BachelorBill",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            "Mess & House Expense Manager",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        TabRow(
            selectedTabIndex = if (isLoginTab) 0 else 1,
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = isLoginTab,
                onClick = { isLoginTab = true; errorMsg = null; infoMsg = null },
                text = { Text("Log In", style = MaterialTheme.typography.titleMedium) }
            )
            Tab(
                selected = !isLoginTab,
                onClick = { isLoginTab = false; errorMsg = null; infoMsg = null },
                text = { Text("Sign Up", style = MaterialTheme.typography.titleMedium) }
            )
        }

        if (!isLoginTab) {
            TextInput(name, { name = it; errorMsg = null }, "Full Name")
        }

        OutlinedTextField(
            value = emailOrPhone,
            onValueChange = { emailOrPhone = it; errorMsg = null },
            label = { Text("Email or Phone Number") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                focusedLabelColor = MaterialTheme.colorScheme.primary,
                unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = password,
            onValueChange = { password = it; errorMsg = null },
            label = { Text("Password (At least 6 characters)") },
            singleLine = true,
            visualTransformation = if (passVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { passVisible = !passVisible }) {
                    Text(if (passVisible) "Hide" else "Show", style = MaterialTheme.typography.labelSmall)
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                focusedLabelColor = MaterialTheme.colorScheme.primary,
                unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        infoMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }

        if (loading) {
            CircularProgressIndicator()
        } else {
            Button(
                onClick = {
                    errorMsg = null
                    infoMsg = null
                    if (emailOrPhone.isBlank()) {
                        errorMsg = "Please enter your email or phone number"
                        return@Button
                    }
                    if (password.length < 6) {
                        errorMsg = "Password must be at least 6 characters long"
                        return@Button
                    }
                    loading = true
                    if (isLoginTab) {
                        AuthManager.login(
                            emailOrPhone,
                            password,
                            onSuccess = { user ->
                                loading = false
                                onAuthSuccess(user)
                            },
                            onError = { err ->
                                loading = false
                                errorMsg = err
                            }
                        )
                    } else {
                        if (name.isBlank()) {
                            loading = false
                            errorMsg = "Please enter your full name"
                            return@Button
                        }
                        AuthManager.signUp(
                            emailOrPhone,
                            password,
                            name,
                            onSuccess = { user ->
                                loading = false
                                onAuthSuccess(user)
                            },
                            onError = { err ->
                                loading = false
                                errorMsg = err
                            }
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isLoginTab) "Log In" else "Create Account")
            }

            if (isLoginTab) {
                TextButton(onClick = { showForgotPassword = true }) {
                    Text("Forgot Password?")
                }
            }
        }
    }

    if (showForgotPassword) {
        var resetEmail by remember { mutableStateOf(emailOrPhone) }
        var resetLoading by remember { mutableStateOf(false) }
        var resetStatus by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showForgotPassword = false },
            title = { Text("Reset Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Enter your registered email address. We will send you a password reset link.")
                    TextInput(resetEmail, { resetEmail = it }, "Email Address")
                    resetStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    if (resetLoading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                }
            },
            confirmButton = {
                TextButton(
                    enabled = resetEmail.isNotBlank() && !resetLoading,
                    onClick = {
                        resetLoading = true
                        AuthManager.forgotPassword(
                            resetEmail,
                            onSuccess = { msg ->
                                resetLoading = false
                                resetStatus = msg
                            },
                            onError = { err ->
                                resetLoading = false
                                resetStatus = err
                            }
                        )
                    }
                ) { Text("Send Reset Email") }
            },
            dismissButton = {
                TextButton(onClick = { showForgotPassword = false }) { Text("Close") }
            }
        )
    }
}
