package com.mouajmd.IceBox

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * 透明无界面中转 Activity：
 * 点击桌面快捷方式后在后台静默 Root 解冻并直接拉起目标应用，不进入极简冰箱主界面。
 */
class ShortcutLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent?.getStringExtra(EXTRA_PACKAGE_NAME)
        if (pkg.isNullOrBlank()) {
            finish()
            return
        }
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
                runOnUiThread { finish() }
            }
        }.start()
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
    }
}
