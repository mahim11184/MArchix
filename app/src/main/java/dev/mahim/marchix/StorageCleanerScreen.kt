package dev.mahim.marchix

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Locale

class StorageCleanerScreen(private val context: Context, private val onBack: () -> Unit) {
    private val blue = Color.rgb(69, 164, 242)
    private val ink = Color.rgb(235, 244, 255)
    private val muted = Color.rgb(157, 179, 204)
    private val panel = Color.rgb(22, 34, 50)
    private val scanner = JunkScanner(context)
    private val analyzer = AppStorageAnalyzer(context)
    private val checked = linkedSetOf<String>()
    private val rows = linkedMapOf<String, JunkScanner.Finding>()
    private lateinit var host: FrameLayout
    private lateinit var cleanupList: LinearLayout
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var progress: ProgressBar
    private lateinit var appList: LinearLayout
    private lateinit var appStatus: TextView
    private lateinit var appProgress: ProgressBar
    private var scanGeneration = 0

    fun createView(): View {
        host = FrameLayout(context).apply { setBackgroundColor(Color.rgb(9, 16, 27)) }
        showCleanup()
        return host
    }

    private fun showCleanup() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 10)
        }
        root.addView(header("Storage cleanup", "Review safe cleanup candidates before deleting"))
        summary = label("Checking storage…", 13f, muted)
        root.addView(summary)
        status = label("Preparing scan…", 12f, muted)
        root.addView(status)
        progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            progressTintList = android.content.res.ColorStateList.valueOf(blue)
        }
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })

        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(action("Rescan") { scan() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(action("App analyzer") { showAppAnalyzer() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(action("Delete selected") { delete() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(actions)
        cleanupList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(context).apply {
            isFillViewport = true
            addView(cleanupList)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        host.removeAllViews()
        host.addView(root)
        refreshSummary()
        scan()
    }

    private fun showAppAnalyzer() {
        scanner.cancel()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 10)
        }
        root.addView(header("App storage analyzer", "Installed apps • APK, app data and cache"))
        appStatus = label("Ready to scan installed apps", 12f, muted)
        root.addView(appStatus)
        appProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(blue)
        }
        root.addView(appProgress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(action("Back to cleanup") { showCleanup() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(action("Scan apps") { scanApps() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(action("Usage access") {
            context.startActivity(analyzer.usageAccessIntent())
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(actions)
        appList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(context).apply {
            isFillViewport = true
            addView(appList)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        host.removeAllViews()
        host.addView(root)
        if (!analyzer.hasUsageAccess()) {
            appList.addView(infoCard(
                "Allow Usage access",
                "Android requires Usage access to read per-app data and cache sizes. You can still view installed apps after granting it."
            ))
            appStatus.text = "Permission required before scanning app storage."
        } else {
            scanApps()
        }
    }

    private fun scanApps() {
        if (!analyzer.hasUsageAccess()) {
            appStatus.text = "Grant Usage access, return here, then tap Scan apps."
            return
        }
        appList.removeAllViews()
        appProgress.progress = 0
        appStatus.text = "Preparing installed-app list…"
        analyzer.scan(
            includeSystem = true,
            onProgress = { done, total, name ->
                (context as? android.app.Activity)?.runOnUiThread {
                    appProgress.progress = if (total > 0) done * 100 / total else 0
                    appStatus.text = "Scanning $done of $total • $name"
                }
            },
            onDone = { apps ->
                (context as? android.app.Activity)?.runOnUiThread {
                    appProgress.progress = 100
                    appStatus.text = "${apps.size} apps • sorted by total storage"
                    renderApps(apps)
                }
            },
            onError = { message ->
                (context as? android.app.Activity)?.runOnUiThread {
                    appStatus.text = message
                }
            }
        )
    }

    private fun renderApps(apps: List<AppStorageAnalyzer.AppSize>) {
        appList.removeAllViews()
        val maxSize = apps.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
        apps.forEach { app ->
            val card = horizontalCard()
            val icon = ImageView(context).apply {
                try { setImageDrawable(app.app.loadIcon(context.packageManager)) }
                catch (_: Exception) { setImageResource(android.R.drawable.sym_def_app_icon) }
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            card.addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) })
            val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            details.addView(label(app.label, 14f, ink, true))
            details.addView(label("Total ${size(app.totalBytes)}", 12f, blue, true))
            details.addView(label("APK ${size(app.apkBytes)}  •  Data ${size(app.dataBytes)}  •  Cache ${size(app.cacheBytes)}", 10f, muted))
            val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = ((app.totalBytes * 100L) / maxSize).toInt().coerceIn(0, 100)
                progressTintList = android.content.res.ColorStateList.valueOf(blue)
            }
            details.addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(7) })
            card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            card.setOnClickListener {
                try {
                    context.startActivity(analyzer.appSettingsIntent(app.app.packageName))
                } catch (_: Exception) {
                    Toast.makeText(context, "Could not open app settings", Toast.LENGTH_SHORT).show()
                }
            }
            appList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun refreshSummary() {
        try {
            val values = scanner.summary()
            summary.text = "Used ${size(values.third)} / ${size(values.first)}   •   ${size(values.second)} free"
        } catch (_: Exception) {
            summary.text = "Storage information unavailable"
        }
    }

    private fun scan() {
        checked.clear()
        rows.clear()
        cleanupList.removeAllViews()
        progress.isIndeterminate = true
        status.text = "Scanning shared storage…"
        val generation = ++scanGeneration
        scanner.scan(
            progress = { path, count ->
                (context as? android.app.Activity)?.runOnUiThread {
                    if (generation == scanGeneration) status.text = "Scanned $count entries • ${path.takeLast(34)}"
                }
            }
        ) { result ->
            (context as? android.app.Activity)?.runOnUiThread {
                if (generation != scanGeneration) return@runOnUiThread
                progress.isIndeterminate = false
                progress.progress = 100
                status.text = "Scan complete • ${result.scanned} entries • ${result.skipped} skipped"
                result.findings.forEach { rows[it.file.absolutePath] = it }
                renderFindings(result.findings)
            }
        }
    }

    private fun renderFindings(items: List<JunkScanner.Finding>) {
        cleanupList.removeAllViews()
        items.groupBy { it.kind }.forEach { (kind, group) ->
            cleanupList.addView(label("${kind.name.replace('_', ' ')}  •  ${group.size}", 13f, blue, true).apply {
                setPadding(dp(8), dp(14), dp(8), dp(6))
            })
            group.forEach { finding ->
                val card = horizontalCard()
                card.addView(CheckBox(context).apply {
                    buttonTintList = android.content.res.ColorStateList.valueOf(blue)
                    isChecked = checked.contains(finding.file.absolutePath)
                    setOnCheckedChangeListener { _, value ->
                        if (value) checked.add(finding.file.absolutePath)
                        else checked.remove(finding.file.absolutePath)
                    }
                })
                val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                details.addView(label(finding.file.name, 13f, ink, true))
                details.addView(label("${finding.detail}  •  ${size(finding.bytes)}", 11f, muted))
                card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                cleanupList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }
        if (items.isEmpty()) {
            cleanupList.addView(infoCard("Nothing to clean", "No matching cleanup candidates were found. Large files are suggestions only; review them carefully."))
        }
    }

    private fun delete() {
        if (checked.isEmpty()) {
            Toast.makeText(context, "Select items first", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = checked.mapNotNull { rows[it] }
        val message = "Permanently delete ${selected.size} selected item(s)? Review the list first."
        android.app.AlertDialog.Builder(context)
            .setTitle("Confirm deletion")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                var bytes = 0L
                var count = 0
                selected.forEach { finding ->
                    if (scanner.delete(finding)) {
                        bytes += finding.bytes
                        count++
                    }
                }
                checked.clear()
                Toast.makeText(context, "Deleted $count • ${size(bytes)} reported", Toast.LENGTH_LONG).show()
                refreshSummary()
                scan()
            }.show()
    }

    private fun header(title: String, subtitle: String): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(23, 83, 137), Color.rgb(20, 43, 69))).apply { cornerRadius = dp(22).toFloat() }
        }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(action("‹") { if (title == "Storage cleanup") { scanner.cancel(); onBack() } else showCleanup() })
        top.addView(label(title, 21f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(top)
        box.addView(label(subtitle, 12f, Color.rgb(190, 215, 239)))
        return box.apply { (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(12) }
    }

    private fun infoCard(title: String, body: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = cardBackground()
        addView(label(title, 14f, ink, true))
        addView(label(body, 12f, muted))
    }

    private fun horizontalCard() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = cardBackground()
    }

    private fun cardBackground() = GradientDrawable().apply {
        setColor(panel)
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), Color.rgb(43, 65, 88))
    }

    private fun action(value: String, click: () -> Unit) = TextView(context).apply {
        text = value
        textSize = if (value == "‹") 28f else 12f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(153, 210, 255))
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setOnClickListener { click() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
            maxLines = 2
        }

    private fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1048576 -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
        bytes < 1073741824 -> String.format(Locale.US, "%.1f MB", bytes / 1048576f)
        else -> String.format(Locale.US, "%.2f GB", bytes / 1073741824f)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
}
