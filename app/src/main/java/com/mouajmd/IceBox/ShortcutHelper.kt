package com.mouajmd.IceBox

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.util.ArrayDeque

object ShortcutHelper {

    private const val ACTION_PINNED = "com.mouajmd.IceBox.ACTION_SHORTCUT_PINNED"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingQueue = ArrayDeque<String>()
    private var isProcessingQueue = false
    private var receiverRegistered = false
    private var appContextRef: Context? = null

    private val pinReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 上一个已确认添加到桌面，短暂延迟后弹出下一个，避免桌面并发冲突
            mainHandler.postDelayed({
                processNextInQueue()
            }, 350)
        }
    }

    /**
     * 为单个应用请求创建桌面快捷方式（Adaptive 满铺图标，指向 ShortcutLaunchActivity）
     */
    fun createShortcutForPackage(
        context: Context,
        packageName: String,
        withCallback: Boolean = false
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val label = pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
            val drawable = pm.getApplicationIcon(appInfo)
            val iconCompat = buildAdaptiveIconCompat(drawable)

            val launchIntent = Intent(context, ShortcutLaunchActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(ShortcutLaunchActivity.EXTRA_PACKAGE_NAME, packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }

            val shortcutInfo = ShortcutInfoCompat.Builder(context, "icebox_shortcut_$packageName")
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(iconCompat)
                .setIntent(launchIntent)
                .build()

            val callbackIntentSender = if (withCallback) {
                val callbackIntent = Intent(ACTION_PINNED).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                PendingIntent.getBroadcast(context, packageName.hashCode(), callbackIntent, flags).intentSender
            } else {
                null
            }

            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, callbackIntentSender)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 串行队列为多个受管应用逐个请求创建桌面快捷方式：
     * 点完第 1 个「添加到主屏幕」后，收到系统回调再自动弹出第 2 个，绝不互相顶掉。
     */
    fun createShortcutsForAll(context: Context, packages: Collection<String>): Int =
        createShortcutsSequentially(context, packages)

    @Synchronized
    fun createShortcutsSequentially(context: Context, packages: Collection<String>): Int {
        if (packages.isEmpty()) return 0
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return 0

        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (!receiverRegistered) {
            val filter = IntentFilter(ACTION_PINNED)
            ContextCompat.registerReceiver(
                appCtx,
                pinReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }

        var added = 0
        for (pkg in packages) {
            if (!pendingQueue.contains(pkg)) {
                pendingQueue.addLast(pkg)
                added++
            }
        }

        if (!isProcessingQueue) {
            isProcessingQueue = true
            mainHandler.post { processNextInQueue() }
        }
        return added
    }

    @Synchronized
    private fun processNextInQueue() {
        val ctx = appContextRef
        if (ctx == null || pendingQueue.isEmpty()) {
            isProcessingQueue = false
            return
        }
        val nextPkg = pendingQueue.pollFirst() ?: run {
            isProcessingQueue = false
            return
        }
        val ok = createShortcutForPackage(ctx, nextPkg, withCallback = true)
        if (!ok) {
            // 当前包创建失败则跳过，继续下一个
            mainHandler.post { processNextInQueue() }
        }
    }

    /**
     * 使用 AdaptiveBitmap 渲染图标，避免在类原生桌面上被强制缩小塞进白圆里
     */
    private fun buildAdaptiveIconCompat(drawable: Drawable): IconCompat {
        val fullSize = 216
        val bitmap = Bitmap.createBitmap(fullSize, fullSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            // AdaptiveIconDrawable 的背景+前景本身就是按 108dp 全尺寸设计的，直接满画布绘制即可完美贴合系统裁切
            drawable.setBounds(0, 0, fullSize, fullSize)
            drawable.draw(canvas)
        } else if (drawable is BitmapDrawable && drawable.bitmap != null) {
            // 非自适应图标按 Adaptive 安全区（约 72% 居中）绘制，防止边缘被桌面裁切
            val pad = (fullSize * 0.14f).toInt()
            drawable.setBounds(pad, pad, fullSize - pad, fullSize - pad)
            drawable.draw(canvas)
        } else {
            val pad = (fullSize * 0.14f).toInt()
            drawable.setBounds(pad, pad, fullSize - pad, fullSize - pad)
            drawable.draw(canvas)
        }

        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
