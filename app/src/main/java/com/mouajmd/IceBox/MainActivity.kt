package com.mouajmd.IceBox

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CURRENT_VERSION_CODE = 330
private const val PREFS_NAME = "icebox_prefs"
private const val KEY_MANAGED_PACKAGES = "managed_packages"
private const val KEY_AUTO_SHORTCUTS = "auto_create_shortcuts"
private const val KEY_LAST_SEEN_VERSION = "last_seen_version"

private val FrozenColorFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0f) }
)

@Immutable
data class AppItem(
    val name: String,
    val packageName: String,
    val isFrozen: Boolean,
    val isSystem: Boolean = false
)

object IconCache {
    private val cache = LruCache<String, ImageBitmap>(180)

    fun getCached(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun getIcon(pm: PackageManager, packageName: String, sizePx: Int = 112): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val drawable = pm.getApplicationIcon(packageName)
                val bmp = drawableToBitmap(drawable, sizePx).asImageBitmap()
                cache.put(packageName, bmp)
                bmp
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            return if (src.width <= sizePx && src.height <= sizePx) {
                src
            } else {
                Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
            }
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shortcutPkg = intent?.takeIf {
            it.action == ShortcutHelper.ACTION_LAUNCH_SHORTCUT
        }?.getStringExtra(ShortcutHelper.EXTRA_PACKAGE_NAME)

        if (!shortcutPkg.isNullOrBlank()) {
            launchFrozenPackageSilently(shortcutPkg)
            return
        }

        requestMaxRefreshRate()
        enableEdgeToEdge()
        setContent { FrostTheme { FrostVaultScreen() } }
    }

    private fun launchFrozenPackageSilently(pkg: String) {
        Thread {
            try {
                RootShell.unfreezeApp(pkg)
                var launchIntent: Intent? = null
                repeat(10) {
                    launchIntent = packageManager.getLaunchIntentForPackage(pkg)
                    if (launchIntent != null) return@repeat
                    Thread.sleep(80)
                }
                val target = launchIntent
                if (target != null) {
                    target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(target)
                } else {
                    runOnUiThread {
                        Toast.makeText(applicationContext, "无法启动应用: $pkg", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(applicationContext, "解冻启动失败: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                runOnUiThread { finishAndRemoveTask() }
            }
        }.start()
    }

    private fun requestMaxRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return
        val maxMode = currentDisplay.supportedModes.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = maxMode.modeId
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        RootShell.close()
    }
}

@Composable
fun FrostTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

private fun isPackageFrozen(pm: PackageManager, packageName: String): Boolean {
    return try {
        val state = pm.getApplicationEnabledSetting(packageName)
        state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    } catch (_: Exception) {
        false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FrostVaultScreen() {
    val context = LocalContext.current
    val pm = remember { context.packageManager }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val prefs = remember {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!p.contains(KEY_MANAGED_PACKAGES)) {
            val legacy = context.getSharedPreferences("frost_vault_prefs", Context.MODE_PRIVATE)
            val legacySet = legacy.getStringSet("box_packages", null)
            if (!legacySet.isNullOrEmpty()) {
                p.edit().putStringSet(KEY_MANAGED_PACKAGES, legacySet).apply()
            }
        }
        p
    }

    var managedPackages by remember {
        mutableStateOf(prefs.getStringSet(KEY_MANAGED_PACKAGES, emptySet())?.toSet() ?: emptySet())
    }
    var boxApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var autoCreateShortcuts by remember {
        mutableStateOf(prefs.getBoolean(KEY_AUTO_SHORTCUTS, false))
    }

    var showPickerSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var actionTargetApp by remember { mutableStateOf<AppItem?>(null) }
    var batchShortcutApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var batchShortcutIndex by remember { mutableStateOf(0) }
    var showChangelogDialog by remember {
        mutableStateOf(prefs.getInt(KEY_LAST_SEEN_VERSION, 0) < CURRENT_VERSION_CODE)
    }
    var isFreezingAll by remember { mutableStateOf(false) }

    val exportLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val content = LogExporter.collectDiagnostics(context, managedPackages)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "日志已导出", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "导出失败: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    suspend fun reloadManagedApps(packages: Set<String>, syncToHelper: Boolean = false) {
        withContext(Dispatchers.IO) {
            if (syncToHelper) {
                RootShell.syncHelperConfig(packages)
            }
            val loaded = packages.mapNotNull { pkg ->
                try {
                    val info = pm.getApplicationInfo(pkg, 0)
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    AppItem(
                        name = info.loadLabel(pm).toString(),
                        packageName = pkg,
                        isFrozen = isPackageFrozen(pm, pkg),
                        isSystem = isSys
                    )
                } catch (_: Exception) {
                    null
                }
            }.sortedWith(compareBy({ it.isFrozen }, { it.name.lowercase() }))
            withContext(Dispatchers.Main) {
                boxApps = loaded
            }
        }
    }

    fun updateManagedPackages(newSet: Set<String>) {
        val added = newSet - managedPackages
        managedPackages = newSet
        prefs.edit().putStringSet(KEY_MANAGED_PACKAGES, newSet).apply()
        scope.launch {
            reloadManagedApps(newSet, syncToHelper = true)
        }
        if (autoCreateShortcuts && added.size == 1) {
            ShortcutHelper.createShortcutForPackage(context, added.first())
        }
    }

    LaunchedEffect(Unit) {
        reloadManagedApps(managedPackages, syncToHelper = true)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    reloadManagedApps(managedPackages, syncToHelper = false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val unfrozenCount = remember(boxApps) { boxApps.count { !it.isFrozen } }

    fun launchApp(packageName: String) {
        val intent = pm.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            Toast.makeText(context, "该应用无启动入口", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AcUnit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(11.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "极简冰箱",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (boxApps.isEmpty()) "点击右上角 + 添加要冻结的应用"
                            else "共 ${boxApps.size} 个 · ${boxApps.size - unfrozenCount} 个已冻结",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalIconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = "设置")
                    }

                    FilledTonalIconButton(
                        onClick = { showPickerSheet = true },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "添加应用")
                    }
                }
            }
        },
        floatingActionButton = {
            if (boxApps.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (isFreezingAll) return@ExtendedFloatingActionButton
                        val targets = boxApps.filter { !it.isFrozen }.map { it.packageName }
                        if (targets.isEmpty()) {
                            Toast.makeText(context, "列表内应用已全部冻结", Toast.LENGTH_SHORT).show()
                            return@ExtendedFloatingActionButton
                        }
                        isFreezingAll = true
                        scope.launch(Dispatchers.IO) {
                            val ok = RootShell.freezeBatch(targets)
                            withContext(Dispatchers.Main) {
                                isFreezingAll = false
                                if (ok) {
                                    val targetSet = targets.toSet()
                                    boxApps = boxApps.map {
                                        if (it.packageName in targetSet) it.copy(isFrozen = true) else it
                                    }.sortedWith(compareBy({ it.isFrozen }, { it.name.lowercase() }))
                                    Toast.makeText(context, "已冻结 ${targets.size} 个应用", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Root 权限执行失败", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Rounded.AcUnit, contentDescription = null) },
                    text = {
                        Text(
                            text = if (unfrozenCount > 0) "一键冻结 ($unfrozenCount)" else "已全部冻结",
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        if (boxApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.AcUnit,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.outlineVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "冰箱列表为空",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { showPickerSheet = true },
                        shape = CircleShape
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("选择应用加入冰箱")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding() + 4.dp,
                    bottom = innerPadding.calculateBottomPadding() + 92.dp,
                    start = 16.dp,
                    end = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = boxApps,
                    key = { it.packageName },
                    contentType = { "box_app" }
                ) { app ->
                    BoxAppCard(
                        modifier = Modifier.animateItem(
                            fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow)
                        ),
                        app = app,
                        onOpenApp = {
                            if (!app.isFrozen) {
                                launchApp(app.packageName)
                            } else {
                                scope.launch(Dispatchers.IO) {
                                    val ok = RootShell.unfreezeApp(app.packageName)
                                    withContext(Dispatchers.Main) {
                                        if (ok) {
                                            boxApps = boxApps.map {
                                                if (it.packageName == app.packageName) it.copy(isFrozen = false) else it
                                            }.sortedWith(compareBy({ it.isFrozen }, { it.name.lowercase() }))
                                            launchApp(app.packageName)
                                        } else {
                                            Toast.makeText(context, "解冻失败，请检查 Root 权限", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        },
                        onToggleFreeze = {
                            scope.launch(Dispatchers.IO) {
                                val targetFreeze = !app.isFrozen
                                val ok = RootShell.setAppEnabled(app.packageName, enabled = !targetFreeze)
                                withContext(Dispatchers.Main) {
                                    if (ok) {
                                        boxApps = boxApps.map {
                                            if (it.packageName == app.packageName) it.copy(isFrozen = targetFreeze) else it
                                        }.sortedWith(compareBy({ it.isFrozen }, { it.name.lowercase() }))
                                    } else {
                                        Toast.makeText(context, "Root 执行失败", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onLongClick = {
                            actionTargetApp = app
                        }
                    )
                }
            }
        }

        // 长按卡片操作菜单：创建桌面图标 / 移出冰箱
        actionTargetApp?.let { target ->
            AlertDialog(
                onDismissRequest = { actionTargetApp = null },
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text(
                        text = target.name,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    actionTargetApp = null
                                    val ok = ShortcutHelper.createShortcutForPackage(context, target.packageName)
                                    if (!ok) {
                                        Toast.makeText(context, "当前桌面不支持创建快捷方式", Toast.LENGTH_SHORT).show()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Rounded.Home, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("创建桌面图标", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    actionTargetApp = null
                                    updateManagedPackages(managedPackages - target.packageName)
                                    Toast.makeText(context, "已将 ${target.name} 移出列表", Toast.LENGTH_SHORT).show()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                Text(
                                    "移出冰箱",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { actionTargetApp = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (showPickerSheet) {
            AppPickerBottomSheet(
                selectedPackages = managedPackages,
                selfPackageName = context.packageName,
                onTogglePackage = { pkg ->
                    val updated = if (pkg in managedPackages) managedPackages - pkg else managedPackages + pkg
                    updateManagedPackages(updated)
                },
                onDismiss = { showPickerSheet = false }
            )
        }

        if (showSettingsSheet) {
            SettingsBottomSheet(
                autoCreateShortcuts = autoCreateShortcuts,
                managedCount = managedPackages.size,
                onToggleAutoShortcuts = { enabled ->
                    autoCreateShortcuts = enabled
                    prefs.edit().putBoolean(KEY_AUTO_SHORTCUTS, enabled).apply()
                    if (enabled) {
                        if (managedPackages.isEmpty()) {
                            Toast.makeText(context, "已开启，后续加入冰箱的应用将自动创建桌面图标", Toast.LENGTH_SHORT).show()
                        } else {
                            showSettingsSheet = false
                            if (boxApps.isNotEmpty()) {
                                batchShortcutApps = boxApps
                                batchShortcutIndex = 0
                            }
                        }
                    }
                },
                onExportLogs = {
                    exportLogLauncher.launch("icebox_log.txt")
                },
                onOpenAbout = {
                    showSettingsSheet = false
                    showAboutDialog = true
                },
                onDismiss = { showSettingsSheet = false }
            )
        }

        if (batchShortcutApps.isNotEmpty() && batchShortcutIndex < batchShortcutApps.size) {
            val currentApp = batchShortcutApps[batchShortcutIndex]
            val total = batchShortcutApps.size
            val idx = batchShortcutIndex
            AlertDialog(
                onDismissRequest = { batchShortcutApps = emptyList() },
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text(
                        text = "创建桌面图标 (${idx + 1}/$total)",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "当前应用：${currentApp.name}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "点击下方「创建图标」弹出系统窗口；若点「添加到主屏幕」无反应，请直接按住弹窗中的图标拖到桌面，完成后回来点下一个。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            ShortcutHelper.createShortcutForPackage(context, currentApp.packageName)
                            if (idx + 1 < total) {
                                batchShortcutIndex = idx + 1
                            } else {
                                batchShortcutApps = emptyList()
                            }
                        }
                    ) {
                        Text(if (idx + 1 < total) "创建并准备下一个" else "创建最后一个")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (idx + 1 < total) {
                            TextButton(onClick = { batchShortcutIndex = idx + 1 }) {
                                Text("跳过")
                            }
                        }
                        TextButton(onClick = { batchShortcutApps = emptyList() }) {
                            Text("结束")
                        }
                    }
                }
            )
        }

        if (showAboutDialog) {
            AboutDialog(onDismiss = { showAboutDialog = false })
        }

        if (showChangelogDialog) {
            val closeChangelog = {
                prefs.edit().putInt(KEY_LAST_SEEN_VERSION, CURRENT_VERSION_CODE).apply()
                showChangelogDialog = false
            }
            AlertDialog(
                onDismissRequest = closeChangelog,
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text("v3.3 更新内容", fontWeight = FontWeight.Bold)
                },
                text = {
                    Text(
                        text = "• 新增「保留桌面图标」快捷启动，请前往右上角「设置」开启\n" +
                            "• 优化滑动流畅度，选择应用页新增图标\n" +
                            "• 新增弹簧交互与解冻置顶动画",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    TextButton(onClick = closeChangelog) {
                        Text("知道了", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    autoCreateShortcuts: Boolean,
    managedCount: Int,
    onToggleAutoShortcuts: (Boolean) -> Unit,
    onExportLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "保留桌面图标",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "开启后依次为冰箱内应用($managedCount)创建桌面快捷方式（长按卡片也可单独创建）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoCreateShortcuts,
                        onCheckedChange = onToggleAutoShortcuts
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onExportLogs)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "日志导出",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "导出受管列表与相关运行日志用于反馈排查",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenAbout)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "关于 极简冰箱",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "v3.3 · 查看开源仓库与酷安主页",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val repoUrl = "https://github.com/MOUAJMD/IceBox_for_Android"
    val coolapkId = "@C_AJMD_W"

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        icon = {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AcUnit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "关于 极简冰箱 v3.3",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "v3.3 · Material 3 Expressive",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "基于 Kotlin + Jetpack Compose 与 Material Design 3 Expressive 构建的轻量级 Root 应用冻结工具。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl))
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                clipboardManager.setText(AnnotatedString(repoUrl))
                                Toast.makeText(context, "已复制 GitHub 仓库地址", Toast.LENGTH_SHORT).show()
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "GitHub 开源仓库",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "MOUAJMD/IceBox_for_Android",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = "打开链接",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            clipboardManager.setText(AnnotatedString(coolapkId))
                            Toast.makeText(context, "已复制酷安 ID: $coolapkId", Toast.LENGTH_SHORT).show()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "酷安作者主页",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = coolapkId,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BoxAppCard(
    modifier: Modifier = Modifier,
    app: AppItem,
    onOpenApp: () -> Unit,
    onToggleFreeze: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cardScale"
    )

    val containerColor by animateColorAsState(
        targetValue = if (app.isFrozen) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardColor"
    )

    var iconBitmap by remember(app.packageName) { mutableStateOf(IconCache.getCached(app.packageName)) }
    LaunchedEffect(app.packageName) {
        if (iconBitmap == null) {
            iconBitmap = IconCache.getIcon(context.packageManager, app.packageName, sizePx = 112)
        }
    }

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(26.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onOpenApp,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap!!,
                        contentDescription = app.name,
                        colorFilter = if (app.isFrozen) FrozenColorFilter else null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystem) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = "系统",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = if (app.isFrozen) "已冻结 · 点击解冻并打开" else "运行中 · 点击直接打开",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (app.isFrozen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalIconButton(
                onClick = onToggleFreeze,
                shape = CircleShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (app.isFrozen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = if (app.isFrozen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = if (app.isFrozen) Icons.Rounded.PlayArrow else Icons.Rounded.AcUnit,
                    contentDescription = if (app.isFrozen) "解冻" else "冻结",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerBottomSheet(
    selectedPackages: Set<String>,
    selfPackageName: String,
    onTogglePackage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val pm = remember { context.packageManager }

    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { it.packageName != selfPackageName }
                .map { info ->
                    AppItem(
                        name = info.loadLabel(pm).toString(),
                        packageName = info.packageName,
                        isFrozen = !info.enabled,
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                }
                .sortedBy { it.name.lowercase() }
            withContext(Dispatchers.Main) {
                allApps = installed
                isLoading = false
            }
        }
    }

    val filtered = remember(allApps, selectedPackages, query, showSystemApps) {
        allApps.asSequence()
            .filter { showSystemApps || !it.isSystem }
            .filter {
                query.isBlank() ||
                    it.name.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
            .sortedByDescending { it.packageName in selectedPackages }
            .toList()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = "管理冰箱列表 (${selectedPackages.size})",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索应用名称或包名...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "显示系统应用（请谨慎冻结）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Switch(
                    checked = showSystemApps,
                    onCheckedChange = { showSystemApps = it }
                )
            }

            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(
                        items = filtered,
                        key = { it.packageName },
                        contentType = { "picker_app" }
                    ) { app ->
                        PickerAppRow(
                            modifier = Modifier.animateItem(
                                placementSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ),
                            app = app,
                            checked = app.packageName in selectedPackages,
                            onClick = { onTogglePackage(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerAppRow(
    modifier: Modifier = Modifier,
    app: AppItem,
    checked: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var iconBitmap by remember(app.packageName) { mutableStateOf(IconCache.getCached(app.packageName)) }
    LaunchedEffect(app.packageName) {
        if (iconBitmap == null) {
            iconBitmap = IconCache.getIcon(context.packageManager, app.packageName, sizePx = 96)
        }
    }

    val bgColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surface,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "pickerBg"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap!!,
                        contentDescription = app.name,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystem) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = "系统",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已添加",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
