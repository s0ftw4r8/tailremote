package com.reddawn.tailremote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var errorText: TextView
    private lateinit var recentList: LinearLayout
    private lateinit var recentEmpty: TextView
    private val recentUrls = mutableListOf<String>()
    private var pendingScan = false

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            connect(contents)
        }
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (pendingScan) {
                pendingScan = false
                if (granted) launchScanner() else showError(getString(R.string.error_camera_permission))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        urlInput = findViewById(R.id.urlInput)
        errorText = findViewById(R.id.errorText)
        recentList = findViewById(R.id.recentList)
        recentEmpty = findViewById(R.id.recentEmpty)

        loadRecents()
        renderRecents()

        findViewById<Button>(R.id.connectButton).setOnClickListener {
            connect(urlInput.text.toString())
        }
        findViewById<Button>(R.id.scanButton).setOnClickListener {
            requestScan()
        }
        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                connect(urlInput.text.toString())
                true
            } else {
                false
            }
        }

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        val candidate = when (data.scheme?.lowercase(Locale.ROOT)) {
            "http", "https" -> data.toString()
            "tailremote" -> data.getQueryParameter("url")
                ?: data.getQueryParameter("address")
                ?: data.lastPathSegment
            else -> null
        }
        if (!candidate.isNullOrBlank()) connect(candidate)
    }

    private fun requestScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchScanner()
        } else {
            pendingScan = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchScanner() {
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt(getString(R.string.qr_prompt))
            .setBeepEnabled(false)
            .setOrientationLocked(false)
            .setBarcodeImageEnabled(false)
        try {
            scanLauncher.launch(options)
        } catch (_: Exception) {
            showError(getString(R.string.error_scan_failed))
        }
    }

    private fun connect(raw: String) {
        val normalized = normalizeConnectUrl(raw)
        if (normalized == null) {
            showError(getString(R.string.error_invalid_url))
            return
        }
        hideError()
        urlInput.setText(normalized)
        urlInput.setSelection(normalized.length)
        hideKeyboard()
        rememberRecent(normalized)
        startActivity(Intent(this, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_URL, normalized))
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }

    private fun hideError() {
        errorText.visibility = View.GONE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(urlInput.windowToken, 0)
        urlInput.clearFocus()
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    private fun loadRecents() {
        recentUrls.clear()
        val raw = prefs().getString(KEY_RECENTS, null) ?: return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val value = array.optString(i)
                if (value.isNotBlank()) recentUrls.add(value)
            }
        } catch (_: Exception) {
            // Ignore corrupted history and start fresh.
        }
    }

    private fun saveRecents() {
        val array = JSONArray()
        recentUrls.forEach { array.put(it) }
        prefs().edit().putString(KEY_RECENTS, array.toString()).apply()
    }

    private fun rememberRecent(url: String) {
        recentUrls.remove(url)
        recentUrls.add(0, url)
        while (recentUrls.size > MAX_RECENTS) recentUrls.removeAt(recentUrls.size - 1)
        saveRecents()
        renderRecents()
    }

    private fun removeRecent(url: String) {
        if (recentUrls.remove(url)) {
            saveRecents()
            renderRecents()
            Toast.makeText(this, R.string.recent_removed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderRecents() {
        recentList.removeAllViews()
        recentEmpty.visibility = if (recentUrls.isEmpty()) View.VISIBLE else View.GONE
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        for (url in recentUrls) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_recent_item)
                setPadding(dp(14), dp(10), dp(6), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { connect(url) }
            }
            val label = TextView(this).apply {
                text = displayLabel(url)
                textSize = 13f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val remove = TextView(this).apply {
                text = "\u2715"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                contentDescription = getString(R.string.recent_remove)
                setBackgroundResource(R.drawable.bg_recent_remove)
                isClickable = true
                isFocusable = true
                setOnClickListener { removeRecent(url) }
            }
            row.addView(remove, LinearLayout.LayoutParams(dp(38), dp(38)))

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            recentList.addView(row, params)
        }
    }

    private fun displayLabel(url: String): String {
        val uri = Uri.parse(url)
        val host = uri.host
        if (host.isNullOrBlank()) return url
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val path = uri.path.orEmpty()
        val query = if (uri.encodedQuery.isNullOrEmpty()) "" else "?${uri.encodedQuery}"
        return "$host$port$path$query"
    }

    companion object {
        private const val PREFS_NAME = "tailremote"
        private const val KEY_RECENTS = "recent_urls"
        private const val MAX_RECENTS = 8

        /**
         * Accepts links produced by the desktop apps:
         *   http://192.168.1.10:7444/t/<token>
         *   HTTP://192.168.1.10:7444/T/<token>   (QR code)
         *   http://192.168.1.10:7444/?token=<token> (legacy)
         * and bare host[:port] input.
         */
        fun normalizeConnectUrl(raw: String): String? {
            var value = raw.trim()
            if (value.isEmpty()) return null
            if (value.startsWith("\"") && value.endsWith("\"") && value.length > 1) {
                value = value.substring(1, value.length - 1).trim()
            }
            if (value.isEmpty()) return null
            if (!value.contains("://")) value = "http://$value"

            val uri = try {
                Uri.parse(value)
            } catch (_: Exception) {
                return null
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null

            var path = uri.path ?: ""
            if (path.startsWith("/T/")) path = "/t/" + path.substring(3)

            return uri.buildUpon()
                .scheme(scheme)
                .path(path)
                .build()
                .toString()
        }
    }
}
