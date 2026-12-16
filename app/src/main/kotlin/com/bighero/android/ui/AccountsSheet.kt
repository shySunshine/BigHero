package com.bighero.android.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bighero.android.BigHeroUiState
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.LoginTokenPayload
import com.bighero.android.ui.theme.BigHeroTheme

@Composable
internal fun AccountsSheetContent(
  state: BigHeroUiState,
  clickerCountsFlow: StateFlow<Map<String, Long>>,
  loadStatesFlow: StateFlow<Map<String, AccountLoadState>>,
  onSelect: (String) -> Unit,
  onStart: (String) -> Unit,
  onStop: (String) -> Unit,
  onRename: (String, String, String) -> Unit,
  onDelete: (String) -> Unit,
  onAdd: () -> Unit,
  onImport: () -> Unit,
  onExportActive: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  val clickerCounts by clickerCountsFlow.collectAsStateWithLifecycle()
  val loadStates by loadStatesFlow.collectAsStateWithLifecycle()
  var pendingDeleteAccount by remember { mutableStateOf<Account?>(null) }
  var pendingRenameAccount by remember { mutableStateOf<Account?>(null) }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = 16.dp, vertical = 4.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = "账号管理",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = palette.ink,
        )
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = palette.accentSoft,
          border = BorderStroke(1.dp, palette.accentBorder),
        ) {
          Text(
            text = "在线 ${state.runningAccountIds.size}/${state.settings.maxConcurrent}",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.primary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
          onClick = onImport,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, palette.border),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
          modifier = Modifier.height(36.dp),
        ) {
          Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(4.dp))
          Text("导入", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Button(
          onClick = onAdd,
          shape = RoundedCornerShape(10.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = palette.primary,
            contentColor = palette.onPrimary,
          ),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
          modifier = Modifier.height(36.dp),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("新建", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
      }
    }

    if (state.accounts.isEmpty()) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(vertical = 28.dp, horizontal = 16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.PersonAdd,
            contentDescription = null,
            tint = palette.muted,
            modifier = Modifier.size(28.dp),
          )
          Text("暂无游戏账号", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
          Text("点击右上角「新建」或「导入」添加第一个账号", fontSize = 12.sp, color = palette.muted)
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        itemsIndexed(state.accounts, key = { _, a -> a.id }) { idx, acc ->
          val isActive = acc.id == state.activeAccountId
          val isRunning = state.runningAccountIds.contains(acc.id)
          val loadState = loadStates[acc.id]
          val isLoading = isRunning && loadState?.isLoading == true
          val clickCount = clickerCounts[acc.id]
          val cardColor by animateColorAsState(
            targetValue = if (isActive) palette.accentSoft else palette.card,
            animationSpec = tween(durationMillis = 180),
            label = "accountCardColor",
          )
          val cardBorderColor by animateColorAsState(
            targetValue = if (isActive) palette.primary else palette.border,
            animationSpec = tween(durationMillis = 180),
            label = "accountCardBorder",
          )
          val statusColor by animateColorAsState(
            targetValue = when {
              loadState == AccountLoadState.ERROR -> palette.danger
              loadState == AccountLoadState.LOGIN || isLoading -> palette.primary
              isRunning -> palette.green
              else -> palette.muted
            },
            animationSpec = tween(durationMillis = 180),
            label = "accountStatusColor",
          )

          Surface(
            onClick = { onSelect(acc.id) },
            shape = RoundedCornerShape(13.dp),
            color = cardColor,
            border = BorderStroke(
              width = if (isActive) 1.5.dp else 1.dp,
              color = cardBorderColor,
            ),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              // Numbered badge
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .size(34.dp)
                  .clip(RoundedCornerShape(9.dp))
                  .background(if (isActive) palette.primary else palette.subtle),
              ) {
                Text(
                  text = "${idx + 1}",
                  fontFamily = FontFamily.Monospace,
                  fontWeight = FontWeight.Bold,
                  fontSize = 13.sp,
                  color = if (isActive) palette.onPrimary else palette.secondary,
                )
              }

              // Name + status + note
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = acc.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  if (isActive) {
                    Surface(
                      shape = RoundedCornerShape(5.dp),
                      color = palette.primary.copy(alpha = 0.14f),
                    ) {
                      Text(
                        text = "当前",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primary,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                      )
                    }
                  }
                }

                Row(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  LiveStatusDot(active = isRunning, size = 6.dp)
                  Text(
                    text = when {
                      loadState == AccountLoadState.LOGIN -> "待登录"
                      loadState == AccountLoadState.ERROR -> "加载失败"
                      isLoading -> "加载中..."
                      isRunning -> "运行中"
                      else -> "未启动"
                    },
                    fontSize = 11.5.sp,
                    fontWeight = if (isRunning) FontWeight.Medium else FontWeight.Normal,
                    color = statusColor,
                  )
                  if (clickCount != null) {
                    Text(
                      text = "· 连点 $clickCount",
                      fontSize = 11.5.sp,
                      fontFamily = FontFamily.Monospace,
                      fontWeight = FontWeight.Medium,
                      color = palette.green,
                    )
                  }
                  if (acc.note.isNotBlank()) {
                    Text(
                      text = "· ${acc.note}",
                      fontSize = 11.5.sp,
                      color = palette.muted,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }

              // Action buttons cluster: Start/Stop, Rename, Delete
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Surface(
                  onClick = { if (isRunning) onStop(acc.id) else onStart(acc.id) },
                  shape = RoundedCornerShape(9.dp),
                  color = if (isRunning) palette.dangerSoft else palette.accentSoft,
                  border = BorderStroke(
                    1.dp,
                    if (isRunning) palette.dangerBorder else palette.accentBorder,
                  ),
                  modifier = Modifier.size(34.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                      contentDescription = if (isRunning) "停止" else "启动",
                      tint = if (isRunning) palette.danger else palette.primary,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }

                Surface(
                  onClick = { pendingRenameAccount = acc },
                  shape = RoundedCornerShape(9.dp),
                  color = palette.subtle,
                  border = BorderStroke(1.dp, palette.borderSubtle),
                  modifier = Modifier.size(34.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.Rounded.Edit,
                      contentDescription = "重命名账号",
                      tint = palette.secondary,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                }

                Surface(
                  onClick = { pendingDeleteAccount = acc },
                  shape = RoundedCornerShape(9.dp),
                  color = palette.subtle,
                  border = BorderStroke(1.dp, palette.borderSubtle),
                  modifier = Modifier.size(34.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.Rounded.DeleteOutline,
                      contentDescription = "删除账号",
                      tint = palette.muted,
                      modifier = Modifier.size(17.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }

    // Export active account login token card
    if (state.activeAccount != null) {
      Surface(
        onClick = onExportActive,
        shape = RoundedCornerShape(12.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .background(palette.accentSoft),
          ) {
            Icon(
              imageVector = Icons.Rounded.ContentCopy,
              contentDescription = null,
              tint = palette.primary,
              modifier = Modifier.size(17.dp),
            )
          }
          Text(
            text = "复制「${state.activeAccount!!.name}」登录码",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    Spacer(Modifier.height(8.dp))
  }

  pendingRenameAccount?.let { target ->
    RenameAccountDialog(
      account = target,
      onDismiss = { pendingRenameAccount = null },
      onConfirm = { newName, newNote ->
        onRename(target.id, newName, newNote)
        pendingRenameAccount = null
      },
    )
  }

  pendingDeleteAccount?.let { target ->
    AlertDialog(
      onDismissRequest = { pendingDeleteAccount = null },
      containerColor = palette.card,
      shape = RoundedCornerShape(20.dp),
      icon = {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(palette.dangerSoft),
        ) {
          Icon(
            imageVector = Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = palette.danger,
            modifier = Modifier.size(22.dp),
          )
        }
      },
      title = {
        Text(
          text = "确认删除账号？",
          fontWeight = FontWeight.Bold,
          fontSize = 17.sp,
          color = palette.ink,
        )
      },
      text = {
        Text(
          text = "将删除「${target.name}」并清除该账号的登录记录，删除后无法恢复。",
          fontSize = 13.5.sp,
          color = palette.secondary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDelete(target.id)
            pendingDeleteAccount = null
          },
          shape = RoundedCornerShape(10.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = palette.dangerSolid,
            contentColor = MaterialTheme.colorScheme.onError,
          ),
        ) {
          Text("确认删除", fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteAccount = null }) {
          Text("取消", color = palette.secondary)
        }
      },
    )
  }
}

@Composable
private fun RenameAccountDialog(
  account: Account,
  onDismiss: () -> Unit,
  onConfirm: (String, String) -> Unit,
) {
  val palette = BigHeroTheme.palette
  var name by remember(account.id) { mutableStateOf(account.name) }
  var note by remember(account.id) { mutableStateOf(account.note) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.card,
    shape = RoundedCornerShape(20.dp),
    title = {
      Text(
        text = "重命名账号",
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        color = palette.ink,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("账号名称") },
          singleLine = true,
          shape = RoundedCornerShape(11.dp),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("备注（可选）") },
          placeholder = { Text("例如：大号 / 挂机小号", fontSize = 13.sp) },
          singleLine = true,
          shape = RoundedCornerShape(11.dp),
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(name, note) },
        enabled = name.isNotBlank(),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = palette.primary,
          contentColor = palette.onPrimary,
        ),
      ) {
        Text("保存", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("取消", color = palette.secondary)
      }
    },
  )
}

@Composable
internal fun AddAccountDialog(
  defaultName: String,
  defaultUrl: String,
  onDismiss: () -> Unit,
  onConfirm: (String, String, String) -> Unit,
) {
  val palette = BigHeroTheme.palette
  var name by remember { mutableStateOf(defaultName) }
  var note by remember { mutableStateOf("") }
  var url by remember { mutableStateOf(defaultUrl) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.card,
    shape = RoundedCornerShape(20.dp),
    title = {
      Text(
        text = "新建游戏账号",
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        color = palette.ink,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("账号名称") },
          singleLine = true,
          shape = RoundedCornerShape(11.dp),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("备注（可选）") },
          placeholder = { Text("例如：大号 / 挂机小号", fontSize = 13.sp) },
          singleLine = true,
          shape = RoundedCornerShape(11.dp),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = url,
          onValueChange = { url = it },
          label = { Text("游戏地址") },
          singleLine = true,
          shape = RoundedCornerShape(11.dp),
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(name, note, url) },
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = palette.primary,
          contentColor = palette.onPrimary,
        ),
      ) {
        Text("创建并启动", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("取消", color = palette.secondary)
      }
    },
  )
}

@Composable
internal fun ImportLoginDialog(
  hasActiveAccount: Boolean,
  activeAccountName: String,
  onPasteClipboard: () -> String,
  onReadFileUri: suspend (Uri) -> String,
  onInspectToken: suspend (String) -> Result<LoginTokenPayload>,
  onDismiss: () -> Unit,
  onConfirm: (String, String, Boolean) -> Unit,
) {
  val palette = BigHeroTheme.palette
  val coroutineScope = rememberCoroutineScope()
  var token by remember { mutableStateOf("") }
  var name by remember { mutableStateOf("") }
  var overwrite by remember { mutableStateOf(false) }
  var inspected by remember { mutableStateOf<Result<LoginTokenPayload>?>(null) }

  LaunchedEffect(token) {
    inspected = if (token.isBlank()) null else onInspectToken(token)
  }
  val isLargeToken = token.length > 600

  val filePicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      coroutineScope.launch {
        val content = onReadFileUri(uri)
        if (content.isNotBlank()) {
          token = content
        }
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.card,
    shape = RoundedCornerShape(20.dp),
    title = {
      Text(
        text = "导入登录码",
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        color = palette.ink,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // Two lossless import actions: Direct Clipboard + File (.txt)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Surface(
            onClick = { token = onPasteClipboard() },
            shape = RoundedCornerShape(10.dp),
            color = palette.accentSoft,
            border = BorderStroke(1.dp, palette.accentBorder),
            modifier = Modifier.weight(1f),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.ContentPaste,
                contentDescription = null,
                tint = palette.primary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(5.dp))
              Text(
                text = "剪贴板粘贴",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.primary,
              )
            }
          }

          Surface(
            onClick = { filePicker.launch(arrayOf("text/*", "*/*")) },
            shape = RoundedCornerShape(10.dp),
            color = palette.subtle,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.weight(1f),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = palette.secondary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(5.dp))
              Text(
                text = "从文件导入",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
              )
            }
          }
        }

        // Validation status card (avoids rendering huge Base64 strings inside TextField)
        val currentInspected = inspected
        if (currentInspected != null) {
          val payload = currentInspected.getOrNull()
          if (payload != null) {
            Surface(
              shape = RoundedCornerShape(11.dp),
              color = palette.greenSoft,
              border = BorderStroke(1.dp, palette.greenBorder),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.CheckCircle,
                  contentDescription = null,
                  tint = palette.green,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = "登录码有效 · ${payload.resolvedName.ifBlank { "未命名账号" }}",
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = palette.green,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                TextButton(
                  onClick = { token = "" },
                  contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                  Text("清除", fontSize = 11.5.sp, color = palette.secondary)
                }
              }
            }
          } else {
            Surface(
              shape = RoundedCornerShape(11.dp),
              color = palette.dangerSoft,
              border = BorderStroke(1.dp, palette.dangerBorder),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Text(
                  text = currentInspected.exceptionOrNull()?.message ?: "登录码解析失败",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  color = palette.danger,
                )
                Text(
                  text = "提示：聊天软件可能会截断较长文本，建议在电脑端保存为文件后点击「从文件导入」",
                  fontSize = 11.sp,
                  color = palette.secondary,
                )
              }
            }
          }
        }

        if (!isLargeToken) {
          OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("或手动粘贴登录码") },
            placeholder = { Text("建议使用上方按钮粘贴或导入文件", fontSize = 12.sp) },
            maxLines = 3,
            shape = RoundedCornerShape(11.dp),
            modifier = Modifier.fillMaxWidth(),
          )
        }

        if (hasActiveAccount) {
          Surface(
            shape = RoundedCornerShape(11.dp),
            color = palette.subtle,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "覆盖当前「$activeAccountName」",
                fontSize = 12.5.sp,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              Switch(checked = overwrite, onCheckedChange = { overwrite = it })
            }
          }
        }

        if (!overwrite) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("新账号名称（留空沿用原名）") },
            singleLine = true,
            shape = RoundedCornerShape(11.dp),
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(token, name, overwrite) },
        enabled = inspected?.isSuccess == true,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = palette.primary,
          contentColor = palette.onPrimary,
        ),
      ) {
        Text("导入并登录", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("取消", color = palette.secondary)
      }
    },
  )
}
