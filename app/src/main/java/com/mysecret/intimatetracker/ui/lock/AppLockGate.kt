package com.mysecret.intimatetracker.ui.lock

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.db.SettingsDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppLockViewModel @Inject constructor(
    private val settings: SettingsDao,
    private val syncScheduler: com.mysecret.intimatetracker.data.sync.SyncTrigger,
) : ViewModel() {

    var enabled by mutableStateOf(false)
        private set

    /** 首次从设置表读完之前不要动 FLAG_SECURE，避免启动瞬间把已开启的保护清掉。 */
    var ready by mutableStateOf(false)
        private set

    var unlocked by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            enabled = settings.get(KEY_ENABLED) == "true"
            ready = true
        }
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        unlocked = !value
        viewModelScope.launch {
            settings.put(SettingEntity(KEY_ENABLED, value.toString()))
            syncScheduler.onLocalChange()
        }
    }

    fun markUnlocked() {
        unlocked = true
    }

    companion object {
        const val KEY_ENABLED = "lock.enabled"
    }
}

@Composable
fun AppLockGate(
    content: @Composable () -> Unit,
    viewModel: AppLockViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    // 应用锁开关是运行时可切的；FLAG_SECURE 必须跟着变，否则刚开启时仍能被截屏/进最近任务预览。
    LaunchedEffect(viewModel.ready, viewModel.enabled, activity) {
        if (!viewModel.ready) return@LaunchedEffect
        val window = activity?.window ?: return@LaunchedEffect
        if (viewModel.enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
    when {
        !viewModel.enabled -> content()
        viewModel.unlocked -> content()
        else -> LockScreen(onUnlock = viewModel::markUnlocked)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    var message by remember { mutableStateOf<String?>(null) }
    // 仅用于解锁按钮的 loading 视觉状态，验证逻辑本身仍是 BiometricPrompt
    var verifying by remember { mutableStateOf(false) }

    fun prompt() {
        val activity = context as? FragmentActivity ?: return
        val manager = BiometricManager.from(context)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        when (manager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> Unit
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            -> message = "设备不支持生物识别"
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> message = "请先在系统设置中录入指纹或锁屏密码"
            else -> message = "无法使用生物识别"
        }

        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    verifying = false
                    onUnlock()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    verifying = false
                    message = errString.toString()
                }
            },
        )
        verifying = true
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(appName)
                .setSubtitle("验证后查看记录")
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMediumEmphasized,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "已锁定",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
            // 胶囊解锁按钮：验证进行中显示 LoadingIndicator，避免重复点按
            Button(
                onClick = { prompt() },
                enabled = !verifying,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 30.dp, vertical = 14.dp),
            ) {
                if (verifying) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.size(10.dp))
                } else {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    text = "解锁",
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            }
            message?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
