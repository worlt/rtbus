package com.trackr.ui.components.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider

@Composable
fun CustomSourceDialog(
    current: CustomSourceConfig,
    onSave: (CustomSourceConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var providerName by rememberSaveable { mutableStateOf(current.provider.name) }
    val provider = TransitApiProvider.entries.firstOrNull { it.name == providerName } ?: TransitApiProvider.NONE
    var baseUrl by rememberSaveable { mutableStateOf(current.baseUrl.ifBlank { provider.defaultBaseUrl }) }
    var token by rememberSaveable { mutableStateOf(current.token) }
    var providerMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val candidate = CustomSourceConfig(
        provider = provider, baseUrl = baseUrl, token = token.takeIf { provider.acceptsBearerToken }.orEmpty()
    )
    val urlError = provider != TransitApiProvider.NONE && baseUrl.isNotBlank() && !candidate.isConfigured
    val canSave = provider == TransitApiProvider.NONE || candidate.isConfigured

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("实时数据 API") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "官方数据源会自动填入 API 地址，无需申请 Key。自建服务可填写可选 Key。选择“无”可移除数据源。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box {
                    TextButton(onClick = { providerMenuExpanded = true }) { Text("数据源：${provider.displayName}") }
                    DropdownMenu(
                        expanded = providerMenuExpanded,
                        onDismissRequest = { providerMenuExpanded = false }
                    ) {
                        TransitApiProvider.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.displayName) },
                                onClick = {
                                    providerName = option.name
                                    baseUrl = option.defaultBaseUrl
                                    token = ""
                                    providerMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                if (provider != TransitApiProvider.NONE) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("API 基础地址") },
                        placeholder = { Text(provider.defaultBaseUrl.ifBlank { "https://example.com/rtbus" }) },
                        singleLine = true,
                        isError = urlError,
                        supportingText = if (urlError) {
                            { Text("请输入有效的 HTTPS 地址，不要附加查询参数") }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (provider.acceptsBearerToken) {
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text("API Key / Bearer Token（可选）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(if (provider == TransitApiProvider.NONE) CustomSourceConfig(setupCompleted = true) else candidate.copy(setupCompleted = true)) }, enabled = canSave) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 首次选择；“无”同样会完成设置，并允许以后从首页添加。 */
@Composable
fun DataSourceSetupDialog(current: CustomSourceConfig, onSave: (CustomSourceConfig) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) {
        CustomSourceDialog(current, onSave, onDismiss = { editing = false })
    } else {
        AlertDialog(
            onDismissRequest = { onSave(CustomSourceConfig(setupCompleted = true)) },
            title = { Text("选择数据源") },
            text = { Text("添加公交 API 获取实时数据，也可以选择无，之后再添加。") },
            confirmButton = { TextButton(onClick = { editing = true }) { Text("添加数据源") } },
            dismissButton = {
                TextButton(onClick = { onSave(CustomSourceConfig(setupCompleted = true)) }) { Text("无") }
            }
        )
    }
}
