/**
 * [INPUT]: 依赖 ai 包的 RemotePreset、RemoteChat 与 ApiKeyStore，以及 GlassControls 的输入框。
 * [OUTPUT]: RemoteAiSection 填写在线服务的地址、模型和密钥，测试连接，并选择写作、翻译和语音里谁使用它。
 * [POS]: 写作助手页的一张卡片。密钥只进 ApiKeyStore，不写入设置文件和备份。
 *   失败按 Reason 换成 string 资源里的话，只原样显示服务自己的报错。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ai.ApiKeyStore
import com.yuanzhe.kotomo.ai.RemoteChat
import com.yuanzhe.kotomo.ai.RemotePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A service the section offers to fill in: its name, base URL and a model to start from ("" to pick from the list). */
private data class Provider(val name: String, val baseUrl: String, val model: String)

/**
 * The services offered in one tap; any other OpenAI-compatible one can be typed in. Model names
 * change often: Models lists what the service offers today.
 */
private val PROVIDERS = listOf(
    Provider("DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
    Provider("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    Provider("Kimi", "https://api.moonshot.cn/v1", "kimi-k3"),
    Provider("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", ""),
    Provider("豆包", "https://ark.cn-beijing.volces.com/api/v3", ""),
    Provider("硅基流动", "https://api.siliconflow.cn/v1", ""),
    Provider("OpenAI", "https://api.openai.com/v1", ""),
    Provider("Claude", "https://api.anthropic.com/v1", ""),
)

/**
 * Draws the online model section of the AI page (`ai.remote.*`): a service (one tap fills its
 * address), the model (Models lists the service's own), the API key (kept encrypted, never shown
 * again in full), what it replaces the phone's models for, and Test.
 * Side effects: saves the settings and the key as they are edited; Test and Models call the
 * service with the key.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteAiSection(settings: Settings, store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val remote = settings.ai.remote
    val update = { change: (RemoteAi) -> RemoteAi -> store.set { it.copy(ai = it.ai.copy(remote = change(it.ai.remote))) } }
    var url by remember(remote.baseUrl) { mutableStateOf(remote.baseUrl) }
    var model by remember(remote.model) { mutableStateOf(remote.model) }
    var key by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(ApiKeyStore.get(context) != null) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.remote_failed)
    val ok = stringResource(R.string.remote_ok)
    val noKey = stringResource(R.string.remote_no_key)
    val cancelled = stringResource(R.string.remote_cancelled)
    val httpsOnly = stringResource(R.string.remote_https_only)
    val noConnection = stringResource(R.string.remote_no_connection)
    val badAddress = stringResource(R.string.remote_bad_address)
    // 服务自己的报错原样显示；其余原因用自己的话说，不露出异常名。
    val describe = { f: RemoteChat.Failure ->
        when (f.reason) {
            RemoteChat.Reason.SERVICE -> "$failed ${f.code} ${f.detail}"
            RemoteChat.Reason.CANCELLED -> cancelled
            RemoteChat.Reason.HTTPS_ONLY -> "$failed $httpsOnly"
            RemoteChat.Reason.ADDRESS -> "$failed $badAddress"
            RemoteChat.Reason.CONNECTION -> "$failed $noConnection"
        }
    }

    Section(stringResource(R.string.remote_section)) {
        Inset {
            Note(stringResource(R.string.remote_note))
            // A private build's sealed preset: the right password sets everything up at once.
            if (remember { RemotePreset.present(context) }) {
                var password by remember { mutableStateOf("") }
                var unlocking by remember { mutableStateOf(false) }
                val wrong = stringResource(R.string.remote_preset_wrong)
                val done = stringResource(R.string.remote_preset_done)
                SoftField(
                    password, { password = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.remote_preset_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                PillButton(enabled = !unlocking && password.isNotEmpty(), onClick = {
                    unlocking = true
                    val typed = password
                    scope.launch {
                        val preset = withContext(Dispatchers.Default) { RemotePreset.unlock(context, typed) }
                        unlocking = false
                        if (preset == null) {
                            status = wrong
                        } else {
                            ApiKeyStore.set(context, preset.key)
                            hasKey = true
                            url = preset.baseUrl
                            model = preset.model
                            password = ""
                            // Everything the phone's models did goes to the online model.
                            update { it.copy(baseUrl = preset.baseUrl, model = preset.model, writing = true, translate = true, voice = true) }
                            store.set { it.copy(ai = it.ai.copy(enabled = true)) }
                            status = "$done ${preset.model}"
                        }
                    }
                }) { Text(stringResource(R.string.remote_preset_unlock)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PROVIDERS.forEach { p ->
                    Pill(p.name, remote.baseUrl == p.baseUrl) {
                        url = p.baseUrl
                        if (p.model.isNotEmpty() || remote.baseUrl != p.baseUrl) model = p.model
                        models = emptyList()
                        update { it.copy(baseUrl = p.baseUrl, model = model) }
                    }
                }
            }
            SoftField(
                url, { url = it },
                Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && url != remote.baseUrl) update { r -> r.copy(baseUrl = url.trim()) } },
                label = { Text(stringResource(R.string.remote_url)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            SoftField(
                key, { key = it },
                Modifier.fillMaxWidth().onFocusChanged {
                    if (!it.isFocused && key.isNotBlank()) {
                        ApiKeyStore.set(context, key)
                        key = ""
                        hasKey = true
                    }
                },
                label = { Text(stringResource(if (hasKey) R.string.remote_key_saved else R.string.remote_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            SoftField(
                model, { model = it },
                Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && model != remote.model) update { r -> r.copy(model = model.trim()) } },
                label = { Text(stringResource(R.string.remote_model)) },
                singleLine = true,
            )
            if (models.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    models.take(40).forEach { m ->
                        Pill(m, m == remote.model) {
                            model = m
                            update { it.copy(model = m) }
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(onClick = {
                    if (key.isNotBlank()) { ApiKeyStore.set(context, key); key = ""; hasKey = true }
                    val k = ApiKeyStore.get(context) ?: return@PillButton run { status = noKey }
                    status = "…"
                    scope.launch {
                        status = try {
                            models = withContext(Dispatchers.IO) { RemoteChat.models(url, k) }
                            null
                        } catch (e: RemoteChat.Failure) {
                            describe(e)
                        }
                    }
                }) { Text(stringResource(R.string.remote_models)) }
                PillButton(onClick = {
                    if (key.isNotBlank()) { ApiKeyStore.set(context, key); key = ""; hasKey = true }
                    update { it.copy(baseUrl = url.trim(), model = model.trim()) }
                    val e = RemoteChat.endpoint(context, url, model) ?: return@PillButton run { status = noKey }
                    status = "…"
                    scope.launch {
                        status = try {
                            val answer = withContext(Dispatchers.IO) {
                                RemoteChat.complete(e, listOf("user" to "只回答两个字：你好"), 0f, 20, timeoutMs = 20_000)
                            }
                            "$ok $answer"
                        } catch (f: RemoteChat.Failure) {
                            describe(f)
                        }
                    }
                }) { Text(stringResource(R.string.remote_test)) }
                if (hasKey) {
                    PillButton(onClick = {
                        ApiKeyStore.set(context, null)
                        hasKey = false
                        status = null
                    }) { Text(stringResource(R.string.remote_forget_key)) }
                }
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        RowDivider()
        SwitchRow(R.string.remote_writing, R.string.remote_writing_desc, remote.writing) { on -> update { it.copy(writing = on) } }
        RowDivider()
        SwitchRow(R.string.remote_translate, R.string.remote_translate_desc, remote.translate) { on -> update { it.copy(translate = on) } }
        RowDivider()
        SwitchRow(R.string.remote_voice, R.string.remote_voice_desc, remote.voice) { on -> update { it.copy(voice = on) } }
    }
}
