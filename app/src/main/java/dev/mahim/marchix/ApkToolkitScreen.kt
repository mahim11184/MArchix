package dev.mahim.marchix

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream

/** First APK toolkit screen: local test signing, custom JKS/BKS signing, keystore creation and inspection. */
class ApkToolkitScreen(private val activity: Activity, private val onBack: () -> Unit, private val initialApkUri: Uri? = null) {
    companion object {
        private const val PICK_APK = 7101
        private const val PICK_KEYSTORE = 7102
        private const val SAVE_APK = 7103
        private const val SAVE_KEYSTORE = 7104
        private const val SAVE_IDSIG = 7105
        private const val DEBUG_ALIAS = "marchix-test"
        private const val DEBUG_PASSWORD = "MArchix-Test-Only-2026"
    }
    private val engine = ApkSigningEngine(activity.contentResolver, activity.cacheDir)
    private val jobs = ApkToolkitJobRunner()
    private var apkUri: Uri? = initialApkUri
    private var keystoreUri: Uri? = null
    private var signedOutput: File? = null
    private var generatedKeystore: File? = null
    private lateinit var selectedLabel: TextView
    private lateinit var console: TextView
    private lateinit var root: LinearLayout

    fun createView(): View {
        root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(241,247,253)) }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(222,239,253))
        }
        header.addView(TextView(activity).apply {
            text = "‹"; textSize = 32f; setTextColor(Color.rgb(35,100,160)); setOnClickListener { jobs.cancel(); onBack() }
        }, LinearLayout.LayoutParams(44, -2))
        header.addView(TextView(activity).apply {
            text = "APK Toolkit"; textSize = 22f; setTextColor(Color.rgb(28,48,72)); setTypeface(null, 1)
        })
        root.addView(header)
        selectedLabel = label("No APK selected")
        selectedLabel.setPadding(18, 16, 18, 12)
        root.addView(selectedLabel)
        val selectedUri: Uri? = apkUri
        if (selectedUri != null) {
            val documentName = runCatching { DocumentFile.fromSingleUri(activity, selectedUri)?.name }.getOrNull()
            val displayName = documentName?.takeIf { it.isNotBlank() } ?: "Selected APK"
            selectedLabel.text = "Selected: " + displayName
        }
        action("Choose APK") { pick(PICK_APK, "application/vnd.android.package-archive") }
        action("Cancel current job") { jobs.cancel(); log("Cancellation requested.") }
        action("Inspect APK • metadata + signatures") { inspect() }
        action("Sign with built-in test key") { signWithDebugKey() }
        action("Sign with custom JKS / BKS") { pick(PICK_KEYSTORE, "*/*") }
        action("Generate custom JKS keystore") { generateDialog() }
        action("Save generated keystore") { exportKeystore() }
        root.addView(label("Signing enables v1, v2, v3 and v4. Native libraries are aligned to 16 KB; other uncompressed entries use 4-byte alignment."))
        root.addView(label("Built-in key is TEST ONLY. Never use it for publishing. Keep your production keystore and passwords backed up privately."))
        root.addView(label("Live job console"))
        console = label("Ready.")
        console.setTextIsSelectable(true)
        root.addView(ScrollView(activity).apply { addView(console) }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (apkUri != null) root.post { inspect() }
        return root
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data?.data == null) return
        val uri = data.data!!
        when (requestCode) {
            PICK_APK -> {
                apkUri = uri
                selectedLabel.text = "Selected: " + (DocumentFile.fromSingleUri(activity, uri)?.name ?: uri.lastPathSegment ?: "APK")
                log("APK selected: $uri")
            }
            PICK_KEYSTORE -> {
                keystoreUri = uri
                customKeyDialog()
            }
            SAVE_APK -> {
                val source = signedOutput ?: return
                try {
                    activity.contentResolver.openOutputStream(uri, "w")?.use { output -> source.inputStream().use { it.copyTo(output) } }
                        ?: throw IllegalStateException("Cannot write output document")
                    log("Signed APK saved.")
                    Toast.makeText(activity, "Signed APK saved", Toast.LENGTH_LONG).show()
                    val sidecar = File(source.absolutePath + ".idsig")
                    if (sidecar.isFile) AlertDialog.Builder(activity).setTitle("Export V4 signature sidecar?")
                        .setMessage("The APK installs normally with v1/v2/v3. Export the .idsig file separately for workflows that support v4.")
                        .setNegativeButton("Skip", null).setPositiveButton("Save .idsig") { _, _ -> saveIdsig() }.show()
                } catch (e: Exception) { error(e) }
            }
            SAVE_IDSIG -> {
                val source = signedOutput?.let { File(it.absolutePath + ".idsig") } ?: return
                try {
                    activity.contentResolver.openOutputStream(uri, "w")?.use { output -> source.inputStream().use { it.copyTo(output) } }
                        ?: throw IllegalStateException("Cannot write V4 sidecar")
                    Toast.makeText(activity, "V4 sidecar saved", Toast.LENGTH_LONG).show()
                } catch (e: Exception) { error(e) }
            }
            SAVE_KEYSTORE -> {
                val source = generatedKeystore ?: return
                try {
                    activity.contentResolver.openOutputStream(uri, "w")?.use { output -> source.inputStream().use { it.copyTo(output) } }
                        ?: throw IllegalStateException("Cannot write keystore")
                    Toast.makeText(activity, "Keystore exported. Keep it safe.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) { error(e) }
            }
        }
    }

    private fun pick(code: Int, mime: String) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = mime
            if (code == PICK_APK) putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        }
        activity.startActivityForResult(intent, code)
    }

    private fun inspect() {
        val uri = apkUri ?: return toast("Choose an APK first")
        jobs.submit({ log, cancelled ->
            log("Copying APK into private workspace…")
            val apk = engine.copyToWork(uri)
            if (cancelled()) throw InterruptedException("Cancelled")
            log("Reading package metadata and verifying signatures…")
            ApkInspector(activity).inspect(apk)
        }) { report, event ->
            if (event.error != null) error(event.error)
            else if (report != null) AlertDialog.Builder(activity)
                .setTitle(report.label)
                .setMessage(buildString {
                    append("Package: ").append(report.packageName)
                    append("\nVersion: ").append(report.versionName).append(" (").append(report.versionCode).append(")")
                    append("\nMin SDK: ").append(report.minSdk ?: "unknown")
                    append("\nTarget SDK: ").append(report.targetSdk ?: "unknown")
                    append("\n\nPermissions: ").append(report.requestedPermissions.size)
                    append("\nActivities: ").append(report.activities.size)
                    append("\n\nVerified: ").append(report.signature.verified)
                    append("\nV1: ").append(report.signature.v1).append("  V2: ").append(report.signature.v2)
                    append("\nV3: ").append(report.signature.v3).append("  V4: ").append(report.signature.v4)
                    report.signature.certificateSha256.forEach { append("\nSHA-256: ").append(it) }
                    if (report.signature.warnings.isNotEmpty()) append("\n\nVerification messages:\n").append(report.signature.warnings.take(5).joinToString("\n"))
                }).setPositiveButton("OK", null).show()
        }
    }

    private fun signWithDebugKey() {
        val uri = apkUri ?: return toast("Choose an APK first")
        jobs.submit({ log, cancelled ->
            log("Preparing built-in test key…")
            val keyFile = File(activity.filesDir, "test-keys/marchix-debug.jks")
            if (!keyFile.exists()) {
                ApkKeystoreGenerator.generate(keyFile, DEBUG_ALIAS, DEBUG_PASSWORD.toCharArray(), DEBUG_PASSWORD.toCharArray(), "MArchix Test", "MArchix", 25)
                log("Generated app-private test keystore.")
            }
            val key = engine.loadKeyStore(keyFile, DEBUG_PASSWORD.toCharArray(), DEBUG_ALIAS, DEBUG_PASSWORD.toCharArray())
            log("Copying source APK…")
            val input = engine.copyToWork(uri)
            val output = File(activity.cacheDir, "signed-${System.currentTimeMillis()}.apk")
            log("Signing v1/v2/v3/v4 and aligning ZIP entries…")
            engine.sign(input, output, key)
            log("Verifying output signatures…")
            val verification = engine.verify(output)
            if (!verification.verified) throw IllegalStateException("Output signature verification failed")
            output
        }) { output, event ->
            if (event.error != null) error(event.error)
            else if (output != null) {
                signedOutput = output
                saveSignedApk()
            }
        }
    }

    private fun customKeyDialog() {
        val uri = keystoreUri ?: return
        val alias = EditText(activity).apply { hint = "Key alias" }
        val storePass = EditText(activity).apply { hint = "Keystore password"; inputType = 129 }
        val keyPass = EditText(activity).apply { hint = "Key password"; inputType = 129 }
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 4, 20, 4); addView(alias); addView(storePass); addView(keyPass) }
        AlertDialog.Builder(activity).setTitle("Custom keystore credentials").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Sign") { _, _ ->
                val a = alias.text.toString().trim()
                val sp = storePass.text.toString().toCharArray()
                val kp = keyPass.text.toString().toCharArray()
                val apk = apkUri ?: return@setPositiveButton
                jobs.submit({ log, cancelled ->
                    log("Loading selected keystore…")
                    val keyFile = engine.copyToWork(uri, ".${uri.lastPathSegment?.substringAfterLast('.', "jks") ?: "jks"}")
                    val material = engine.loadKeyStore(keyFile, sp, a, kp)
                    log("Copying and signing APK…")
                    val input = engine.copyToWork(apk)
                    val output = File(activity.cacheDir, "signed-custom-${System.currentTimeMillis()}.apk")
                    engine.sign(input, output, material)
                    if (!engine.verify(output).verified) throw IllegalStateException("Signature verification failed")
                    output
                }) { output, event ->
                    sp.fill('\u0000'); kp.fill('\u0000')
                    if (event.error != null) error(event.error)
                    else if (output != null) { signedOutput = output; saveSignedApk() }
                }
            }.show()
    }

    private fun generateDialog() {
        val alias = EditText(activity).apply { hint = "Alias"; setText("release") }
        val pass = EditText(activity).apply { hint = "Password (6+ characters)"; inputType = 129 }
        val confirm = EditText(activity).apply { hint = "Confirm password"; inputType = 129 }
        val years = EditText(activity).apply { hint = "Validity years"; setText("25"); inputType = 2 }
        val cn = EditText(activity).apply { hint = "Common Name (CN)"; setText("App Publisher") }
        val org = EditText(activity).apply { hint = "Organization"; setText("Personal") }
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(20, 4, 20, 4)
            listOf(alias, pass, confirm, years, cn, org).forEach { addView(it) }
        }
        AlertDialog.Builder(activity).setTitle("Generate JKS keystore").setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton("Cancel", null).setPositiveButton("Generate") { _, _ ->
                val password = pass.text.toString()
                if (password.length < 6 || password != confirm.text.toString()) return@setPositiveButton toast("Passwords must match and contain 6+ characters")
                try {
                    val file = File(activity.filesDir, "keystores/${alias.text.toString().ifBlank { "release" }}-${System.currentTimeMillis()}.jks")
                    ApkKeystoreGenerator.generate(file, alias.text.toString(), password.toCharArray(), password.toCharArray(), cn.text.toString(), org.text.toString(), years.text.toString().toIntOrNull() ?: 25)
                    generatedKeystore = file
                    log("Generated JKS in private app storage: ${file.name}")
                    toast("JKS created. Tap Save generated keystore to export it.")
                } catch (e: Exception) { error(e) }
            }.show()
    }

    private fun saveSignedApk() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_TITLE, "MArchix-signed.apk")
        }
        activity.startActivityForResult(intent, SAVE_APK)
    }
    private fun saveIdsig() {
        val source = signedOutput?.let { File(it.absolutePath + ".idsig") } ?: return toast("No V4 sidecar found")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "MArchix-signed.apk.idsig")
        }
        activity.startActivityForResult(intent, SAVE_IDSIG)
    }
    private fun exportKeystore() {
        val file = generatedKeystore ?: return toast("Generate a keystore first")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        activity.startActivityForResult(intent, SAVE_KEYSTORE)
    }
    private fun action(title: String, click: () -> Unit) {
        val glyph = when {
            title.startsWith("Choose") -> "▣"
            title.startsWith("Inspect") -> "ⓘ"
            title.startsWith("Sign") -> "✓"
            title.startsWith("Generate") -> "＋"
            title.startsWith("Save") -> "↓"
            else -> "⚙"
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 12, 12, 12)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = 16f
                setStroke(1, Color.rgb(222, 233, 245))
            }
            isClickable = true; isFocusable = true; setOnClickListener { click() }
        }
        card.addView(TextView(activity).apply {
            text = glyph; textSize = 22f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(32, 117, 190))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Color.rgb(231, 243, 255)); cornerRadius = 12f }
        }, LinearLayout.LayoutParams(46, 46))
        card.addView(TextView(activity).apply {
            text = title; textSize = 14f; setTextColor(Color.rgb(35, 55, 78)); setTypeface(typeface, 1)
            setPadding(14, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(TextView(activity).apply { text = "›"; textSize = 24f; setTextColor(Color.rgb(135, 154, 174)) })
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { setMargins(14, 4, 14, 7) })
    }
    private fun label(value: String) = TextView(activity).apply {
        text = value; textSize = 12f; setTextColor(Color.rgb(82, 105, 129)); setPadding(18, 8, 18, 8)
    }
    private fun log(value: String) { activity.runOnUiThread { console.append(value + "\n") } }
    private fun toast(value: String) = Toast.makeText(activity, value, Toast.LENGTH_SHORT).show()
    private fun error(t: Throwable) { log("ERROR: " + (t.message ?: t.javaClass.simpleName)); toast(t.message ?: "APK operation failed") }
}
