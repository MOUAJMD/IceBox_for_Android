package com.mouajmd.IceBox

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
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

    const val ACTION_LAUNCH_SHORTCUT = "com.mouajmd.IceBox.ACTION_LAUNCH_SHORTCUT"
    const val EXTRA_PACKAGE_NAME = "extra_package_name"

    private const val ACTION_PINNED = "com.mouajmd.IceBox.ACTION_SHORTCUT_PINNED"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingQueue = ArrayDeque<String>()
    private var isProcessingQueue = false
    private var receiverRegistered = false
    private var appContextRef: Context? = null

    private val pinReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            mainHandler.postDelayed({
                processNextInQueue()
            }, 350)
        }
    }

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

            val mainComponent = ComponentName(context, MainActivity::class.java)
            val launchIntent = Intent(ACTION_LAUNCH_SHORTCUT).apply {
                component = mainComponent
                putExtra(EXTRA_PACKAGE_NAME, packageName)
            }

            val shortcutInfo = ShortcutInfoCompat.Builder(context, "icebox_pin_$packageName")
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(iconCompat)
                .setActivity(mainComponent)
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
            mainHandler.post { processNextInQueue() }
        }
    }

    private fun buildAdaptiveIconCompat(drawable: Drawable): IconCompat {
        val fullSize = 216
        val bitmap = Bitmap.createBitmap(fullSize, fullSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            drawable.setBounds(0, 0, fullSize, fullSize)
            drawable.draw(canvas)
        } else {
            val pad = (fullSize * 0.14f).toInt()
            drawable.setBounds(pad, pad, fullSize - pad, fullSize - pad)
            drawable.draw(canvas)
        }

        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
