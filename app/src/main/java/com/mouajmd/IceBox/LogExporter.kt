package com.mouajmd.IceBox

import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogExporter {
    fun collectDiagnostics(context: Context, managedPackages: Set<String>): String {
        val sb = StringBuilder()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val pInfo = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()

        sb.appendLine("=== IceBox 诊断日志 ===")
        sb.appendLine("导出时间: $time")
        sb.appendLine("版本: ${pInfo?.versionName ?: "3.3"} (${pInfo?.longVersionCode ?: 330})")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("受管应用数量: ${managedPackages.size}")
        sb.appendLine()
        sb.appendLine("=== 本地受管列表 ===")
        managedPackages.sorted().forEach { sb.appendLine(it) }
        sb.appendLine()
        sb.appendLine("=== /data/system/icebox_list.conf ===")
        sb.appendLine(runCatching { RootShell.exec("cat /data/system/icebox_list.conf 2>&1") }.getOrDefault("读取失败"))
        sb.appendLine()
        sb.appendLine("=== 相关 Logcat (最近 200 行) ===")
        val logs = runCatching {
            RootShell.exec("logcat -d -t 200 | grep -iE 'IceBox|Xposed|LSPosed' 2>&1")
        }.getOrDefault("日志采集失败")
        sb.appendLine(logs.ifBlank { "(暂无匹配日志)" })
        return sb.toString()
    }
}
