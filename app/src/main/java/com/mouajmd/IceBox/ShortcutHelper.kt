package com.mouajmd.IceBox

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

object ShortcutHelper {

    /**
     * 为指定包名创建指向 ShortcutLaunchActivity 的桌面快捷方式（原样绘制应用图标）
     */
    fun createShortcutForPackage(context: Context, packageName: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val label = pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
            val drawable = pm.getApplicationIcon(appInfo)
            val bitmap = renderShortcutBitmap(drawable, 192)

            val launchIntent = Intent(context, ShortcutLaunchActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(ShortcutLaunchActivity.EXTRA_PACKAGE_NAME, packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }

            val shortcutInfo = ShortcutInfoCompat.Builder(context, "icebox_shortcut_$packageName")
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(IconCompat.createWithBitmap(bitmap))
                .setIntent(launchIntent)
                .build()

            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 为冰箱内所有受管应用批量请求创建桌面快捷方式
     */
    fun createShortcutsForAll(context: Context, packages: Collection<String>): Int {
        var count = 0
        for (pkg in packages) {
            if (createShortcutForPackage(context, pkg)) {
                count++
            }
        }
        return count
    }

    private fun renderShortcutBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            return if (src.width == sizePx && src.height == sizePx) {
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
