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

private val PANEL_LOGIN_URL = listOf("https://", "mytubepremiun.", "coswbo.com", "/panel/api/check_code.php").joinToString("")
private const val PREFS = "mytube_login"

internal object LoginStore {
    fun isLoggedIn(c: Context): Boolean {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("code", null).isNullOrEmpty()) return false
        val e = p.getString("expires_at", null)?.trim().orEmpty()
        if (e.isEmpty()) return true
        val t = if (e.length <= 10) "$e 23:59:59" else e
        val ms = try { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(t)?.time } catch (_: Exception) { null }
        return ms == null || System.currentTimeMillis() < ms
    }
    fun savedCode(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("code", null)
    fun getDeviceId(c: Context): String {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("device_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("device_id", it).apply() }
    }
    fun save(c: Context, code: String, exp: String?) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("code", code).putString("expires_at", exp).apply()
    fun clear(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("code").remove("expires_at").apply()
}

internal sealed interface LoginResult {
    data class Valid(val expiresAt: String?) : LoginResult
    data object Invalid : LoginResult
    data object Expired : LoginResult
    data object Blocked : LoginResult
    data object NetworkError : LoginResult
}

internal suspend fun validateCode(code: String, deviceId: String = ""): LoginResult = withContext(Dispatchers.IO) {
    try {
        val conn = (URL(PANEL_LOGIN_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        val params = "code=${URLEncoder.encode(code, "UTF-8")}&device_id=${URLEncoder.encode(deviceId, "UTF-8")}"
        conn.outputStream.use { it.write(params.toByteArray()) }
        val body = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        val j = JSONObject(body)
        val exp = j.optString("expires_at").ifEmpty { j.optString("fecha_vencimiento").ifEmpty { j.optString("expira").ifEmpty { null } } }
        when {
            j.optBoolean("ok", false) -> LoginResult.Valid(exp)
            j.optString("reason") == "expired" -> LoginResult.Expired
            j.optString("reason") == "blocked" -> LoginResult.Blocked
            j.optString("reason") in setOf("not_found", "missing_code", "invalid_exp_date") -> LoginResult.Invalid
            else -> LoginResult.NetworkError
        }
    } catch (_: Exception) {
        LoginResult.NetworkError
    }
}

@Composable
internal fun LoginScreen(onSuccess: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<Int?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    fun connect() {
        val v = code.trim()
        if (v.isEmpty() || loading) return
        loading = true
        err = null
        msg = null
        scope.launch {
            when (val r = validateCode(v, LoginStore.getDeviceId(ctx))) {
                is LoginResult.Valid -> {
                    LoginStore.save(ctx, v, r.expiresAt)
                    msg = if (!r.expiresAt.isNullOrBlank()) "Vence: ${r.expiresAt}" else "Acceso activo"
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    delay(1800)
                    onSuccess()
                }
                LoginResult.Expired -> err = R.string.login_expired_code
                LoginResult.Blocked -> err = R.string.login_blocked_code
                LoginResult.Invalid -> err = R.string.login_invalid_code
                LoginResult.NetworkError -> err = R.string.login_network_error
            }
            loading = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .systemBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .border(1.dp, Color(0xFF1E3A26), RoundedCornerShape(32.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painterResource(R.drawable.login_logo),
                null,
                Modifier.size(96.dp).clip(RoundedCornerShape(24.dp))
            )
            Text(
                stringResource(R.string.login_welcome),
                color = Color.White,
                fontSize = 28.sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center
            )
            Text(
                stringResource(R.string.login_enter_code),
                color = Color(0xFFD0D0D0),
                fontSize = 17.sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center
            )
            OutlinedTextField(
                value = code,
                onValueChange = {
                    code = it.filter { c -> c.isLetterOrDigit() }.take(32)
                    err = null
                },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.login_code_hint), color = Color(0xFF6B6B6B)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { connect() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color(0xFF1A1A1A),
                    unfocusedContainerColor = Color(0xFF1A1A1A),
                    focusedBorderColor = Color(0xFF4CAF5C),
                    unfocusedBorderColor = Color(0xFF1E3A26)
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (msg != null) {
                Text(
                    msg!!,
                    color = Color(0xFF4CAF5C),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
            if (err != null) {
                Text(
                    stringResource(err!!),
                    color = Color(0xFFFF5252),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
            Button(
                onClick = { connect() },
                enabled = !loading && code.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF28A745),
                    disabledContainerColor = Color(0xFF28A745)
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        stringResource(R.string.login_connect),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
