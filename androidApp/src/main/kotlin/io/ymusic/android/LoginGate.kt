package io.ymusic.android

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.net.*
import java.util.*
import kotlinx.coroutines.*
import org.json.JSONObject

private val PANEL_LOGIN_URL = listOf("https://", "myspotube.", "coswbo.com", "/panel/api/check_code.php").joinToString("")
private const val PREFS = "mytube_login"
private const val KEY_CODE = "code"
private const val KEY_EXPIRES = "expires_at"
private const val KEY_DEVICE_ID = "device_id"

internal object LoginStore {
    fun isLoggedIn(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_CODE, null).isNullOrEmpty()) return false
        val exp = parseExpiry(prefs.getString(KEY_EXPIRES, null)) ?: return true
        return System.currentTimeMillis() < exp
    }
    fun savedCode(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CODE, null)
    fun savedExpiry(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EXPIRES, null)
    fun getDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var id = prefs.getString(KEY_DEVICE_ID, null)
        if (id.isNullOrEmpty()) {
            id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        }
        return id
    }
    fun save(context: Context, code: String, expiresAt: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CODE, code).putString(KEY_EXPIRES, expiresAt).apply()
    }
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CODE).remove(KEY_EXPIRES).apply()
    }
    private fun parseExpiry(value: String?): Long? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        val (text, pattern) = if (v.length <= 10) "$v 23:59:59" to "yyyy-MM-dd HH:mm:ss" else v to "yyyy-MM-dd HH:mm:ss"
        return try { java.text.SimpleDateFormat(pattern, Locale.US).parse(text)?.time } catch (_: Exception) { null }
    }
}
internal sealed interface LoginResult {
    data class Valid(val expiresAt: String?) : LoginResult
    data object Invalid : LoginResult
    data object Expired : LoginResult
    data object Blocked : LoginResult
    data object NetworkError : LoginResult
}

internal suspend fun validateCode(code: String, deviceId: String): LoginResult = withContext(Dispatchers.IO) {
    try {
        val conn = URL(PANEL_LOGIN_URL).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val params = "code=${URLEncoder.encode(code, "UTF-8")}&device_id=${URLEncoder.encode(deviceId, "UTF-8")}"
        conn.outputStream.use { it.write(params.toByteArray()) }
        val body = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        val json = JSONObject(body)
        val exp = json.optString("expires_at").ifEmpty { json.optString("fecha_vencimiento").ifEmpty { json.optString("expira").ifEmpty { null } } }
        when {
            json.optBoolean("ok", false) -> LoginResult.Valid(exp)
            json.optString("reason") == "expired" -> LoginResult.Expired
            json.optString("reason") == "blocked" -> LoginResult.Blocked
            json.optString("reason") in setOf("not_found", "missing_code", "invalid_exp_date") -> LoginResult.Invalid
            else -> LoginResult.NetworkError
        }
    } catch (_: Exception) { LoginResult.NetworkError }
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
    var expiryMessage by remember { mutableStateOf<String?>(null) }

    fun connect() {
        val value = code.trim()
        if (value.isEmpty() || loading) return
        loading = true; errorRes = null; expiryMessage = null
        scope.launch {
            when (val result = validateCode(value, LoginStore.getDeviceId(context))) {
                is LoginResult.Valid -> {
                    LoginStore.save(context, value, result.expiresAt)
                    val msg = if (!result.expiresAt.isNullOrBlank()) "Vence: ${result.expiresAt}" else "Acceso activo"
                    expiryMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    delay(1800)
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

    Box(Modifier.fillMaxSize().background(LoginBackground).systemBarsPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp)).border(BorderStroke(1.dp, LoginCardBorder), RoundedCornerShape(32.dp)).padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(painter = painterResource(R.drawable.login_logo), contentDescription = null, modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
            Text(stringResource(R.string.login_welcome), color = Color.White, fontSize = 28.sp, fontFamily = LoginFont, textAlign = TextAlign.Center)
            Text(stringResource(R.string.login_enter_code), color = Color(0xFFD0D0D0), fontSize = 17.sp, fontFamily = LoginFont, textAlign = TextAlign.Center)
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isLetterOrDigit() }.take(32); errorRes = null },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.login_code_hint), color = LoginHint) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { connect() }),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedContainerColor = LoginField, unfocusedContainerColor = LoginField, focusedBorderColor = LoginGreen, unfocusedBorderColor = LoginCardBorder),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (expiryMessage != null) Text(text = expiryMessage!!, color = LoginGreen, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (errorRes != null) Text(text = stringResource(errorRes!!), color = Color(0xFFFF5252), fontSize = 14.sp, textAlign = TextAlign.Center)
            Button(
                onClick = { connect() },
                enabled = !loading && code.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = LoginGreen),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                if (loading) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.login_connect), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
