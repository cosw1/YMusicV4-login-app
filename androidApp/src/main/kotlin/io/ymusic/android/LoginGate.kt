package io.ymusic.android

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val PANEL_LOGIN_URL = "https://myspotube.coswbo.com/panel/api/check_code.php"
private const val PREFS = "mytube_login"
private const val KEY_CODE = "code"
private const val KEY_EXPIRES = "expires_at"

internal object LoginStore {
    fun isLoggedIn(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_CODE, null).isNullOrEmpty()) return false
        val exp = parseExpiry(prefs.getString(KEY_EXPIRES, null)) ?: return true
        return System.currentTimeMillis() < exp
    }

    fun savedCode(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CODE, null)

    fun save(context: Context, code: String, expiresAt: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CODE, code).putString(KEY_EXPIRES, expiresAt).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CODE).remove(KEY_EXPIRES).apply()
    }

    private fun parseExpiry(value: String?): Long? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        val (text, pattern) = if (v.length <= 10) "$v 23:59:59" to "yyyy-MM-dd HH:mm:ss" else v to "yyyy-MM-dd HH:mm:ss"
        return try {
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).parse(text)?.time
        } catch (_: java.text.ParseException) {
            null
        }
    }
}

internal sealed interface LoginResult {
    data class Valid(val expiresAt: String?) : LoginResult
    data object Invalid : LoginResult
    data object Expired : LoginResult
    data object Blocked : LoginResult
    data object NetworkError : LoginResult
}

internal suspend fun validateCode(code: String): LoginResult = withContext(Dispatchers.IO) {
    try {
        val conn = URL(PANEL_LOGIN_URL).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write("code=${URLEncoder.encode(code, "UTF-8")}".toByteArray()) }
        val body = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        val json = JSONObject(body)
        when {
            json.optBoolean("ok", false) -> LoginResult.Valid(json.optString("expires_at").ifEmpty { null })
            json.optString("reason") == "expired" -> LoginResult.Expired
            json.optString("reason") == "blocked" -> LoginResult.Blocked
            json.optString("reason") in setOf("not_found", "missing_code", "invalid_exp_date") -> LoginResult.Invalid
            else -> LoginResult.NetworkError
        }
    } catch (_: java.io.IOException) {
        LoginResult.NetworkError
    } catch (_: org.json.JSONException) {
        LoginResult.NetworkError
    }
}

private val LoginBackground = Color(0xFF121212)
private val LoginCardBorder = Color(0xFF1E3A26)
private val LoginGreen = Color(0xFF4CAF5C)
private val LoginField = Color(0xFF1A1A1A)
private val LoginHint = Color(0xFF6B6B6B)
private val LoginFont = FontFamily.Serif

@Composable
internal fun LoginScreen(onSuccess: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    fun connect() {
        val value = code.trim()
        if (value.isEmpty() || loading) return
        loading = true
        errorRes = null
        scope.launch {
            when (val result = validateCode(value)) {
                is LoginResult.Valid -> {
                    LoginStore.save(context, value, result.expiresAt)
                    onSuccess()
                }
                LoginResult.Expired -> errorRes = R.string.login_expired_code
                LoginResult.Blocked -> errorRes = R.string.login_blocked_code
                LoginResult.Invalid -> errorRes = R.string.login_invalid_code
                LoginResult.NetworkError -> errorRes = R.string.login_network_error
            }
            loading = false
        }
    }

    Box(
        Modifier.fillMaxSize().background(LoginBackground).systemBarsPadding().imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .border(BorderStroke(1.dp, LoginCardBorder), RoundedCornerShape(32.dp))
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.login_logo),
                contentDescription = null,
                modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)),
            )
            Text(
                stringResource(R.string.login_welcome),
                color = Color.White,
                fontSize = 28.sp,
                fontFamily = LoginFont,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.login_enter_code),
                color = Color(0xFFD0D0D0),
                fontSize = 17.sp,
                fontFamily = LoginFont,
                textAlign = TextAlign.Center,
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isLetterOrDigit() }.take(32); errorRes = null },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !loading,
                shape = RoundedCornerShape(20.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 20.sp, fontFamily = LoginFont),
                placeholder = { Text(stringResource(R.string.login_code_hint), color = LoginHint, fontSize = 20.sp, fontFamily = LoginFont) },
                isError = errorRes != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { connect() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = LoginField,
                    unfocusedContainerColor = LoginField,
                    focusedBorderColor = LoginGreen,
                    unfocusedBorderColor = LoginGreen,
                    cursorColor = LoginGreen,
                ),
            )
            errorRes?.let {
                Text(stringResource(it), color = Color(0xFFEF5350), fontSize = 14.sp, textAlign = TextAlign.Center)
            }
            Button(
                onClick = ::connect,
                enabled = code.isNotBlank() && !loading,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(27.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LoginGreen,
                    contentColor = Color.White,
                    disabledContainerColor = LoginGreen.copy(alpha = 0.5f),
                    disabledContentColor = Color.White.copy(alpha = 0.7f),
                ),
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.login_connect), fontSize = 20.sp, fontFamily = LoginFont)
                }
            }
        }
    }
}
