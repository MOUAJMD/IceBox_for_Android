package com.mouajmd.IceBox

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

object ShortcutHelper {

    const val ACTION_LAUNCH_SHORTCUT = "com.mouajmd.IceBox.ACTION_LAUNCH_SHORTCUT"
    const val EXTRA_PACKAGE_NAME = "extra_package_name"

    /**
     * 为单个应用请求创建桌面快捷方式（Adaptive 满铺原图标，绑定 MainActivity 静默启动）
     */
    fun createShortcutForPackage(context: Context, packageName: String): Boolean {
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

            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        } catch (_: Exception) {
            false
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
