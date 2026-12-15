package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.launch

/** Plain-language reason a sign-in failed. */
fun signInErrorText(e: Throwable): String = when (e) {
    is SourceException.Unauthorized ->
        "The server didn't accept this API key. Check it in Miniflux under Settings, API Keys."
    is SourceException.Unreachable ->
        "Couldn't reach the server. Check the address, your connection, and that Tailscale is on if you use it."
    is SourceException.NotMiniflux ->
        "Something answered at that address, but not Miniflux. Check the address: just the server, without /v1."
    is SourceException.Server -> "The server reported an error (${e.status}). Try again in a moment."
    else -> "Sign-in failed: ${e.message ?: e::class.simpleName}"
}

/**
 * First launch: server address and API key, checked with `/v1/me` before anything is saved.
 */
@Composable
fun SignInScreen(
    initialUrl: String,
    onSignIn: suspend (url: String, key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Rex", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Sign in to your Miniflux server. Rex reads your feeds and read status from it.",
                style = MaterialTheme.typography.bodyLarge,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; error = null },
                label = { Text("Server address") },
                placeholder = { Text("http://100.64.0.1:8080") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag("server"),
            )
            if (needsUnencryptedWarning(url)) {
                Text(
                    "This address isn't encrypted, so your key and posts would cross the internet in plain text.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("httpWarning"),
                )
            }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; error = null },
                label = { Text("API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("apiKey"),
            )
            Text(
                "Create a key in Miniflux under Settings, API Keys.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("signInError"))
            }
            Button(
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            onSignIn(url, key)
                        } catch (e: Exception) {
                            error = signInErrorText(e)
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && url.isNotBlank() && key.isNotBlank(),
                modifier = Modifier.fillMaxWidth().testTag("signIn"),
            ) {
                if (busy) CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp) else Text("Sign in")
            }
        }
    }
}
