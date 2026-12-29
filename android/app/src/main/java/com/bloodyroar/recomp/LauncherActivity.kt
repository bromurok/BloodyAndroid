package com.bloodyroar.recomp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File

class LauncherActivity : AppCompatActivity() {

    companion object {
        const val PREFS_NAME = "bloodyroar_prefs"
        const val KEY_GAME_PATH = "game_path"
        const val KEY_AUTO_LAUNCH = "auto_launch"
        const val EXTRA_FORCE_PICKER = "force_picker"
    }

    private lateinit var statusText: TextView
    private lateinit var pathText: TextView
    private lateinit var permBtn: Button
    private lateinit var playBtn: Button
    private lateinit var autoCheck: CheckBox

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val resolved = resolveTreeUri(uri)
            if (resolved != null) {
                saveAndRefresh(resolved)
            } else {
                Toast.makeText(this, "No se pudo resolver la ruta de la carpeta", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val pickIsoLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val resolved = resolveDocumentUri(uri)
            if (resolved != null) {
                saveAndRefresh(resolved)
            } else {
                Toast.makeText(this, "No se pudo resolver la ruta del archivo ISO", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val forcePicker = intent.getBooleanExtra(EXTRA_FORCE_PICKER, false)
        val savedPath = prefs.getString(KEY_GAME_PATH, "") ?: ""
        val autoLaunch = prefs.getBoolean(KEY_AUTO_LAUNCH, false)

        if (!forcePicker && autoLaunch && hasStoragePermission() && isValidGamePath(savedPath)) {
            launchGame(savedPath)
            return
        }

        buildUi()
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        if (::permBtn.isInitialized) refreshState()
    }

    private fun buildUi() {
        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1017"))
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(42, 42, 42, 42)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#181C28"))
                cornerRadius = 28f
                setStroke(2, Color.parseColor("#2E364D"))
            }
        }

        val title = TextView(this).apply {
            text = "BLOODY ROAR EXTREME"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val byline = TextView(this).apply {
            text = "Android Port  •  by Bromurok"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F87171"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 4)
        }
        val isEs = (prefs.getString("menu_lang", "es") ?: "es") == "es"
        fun tr(es: String, en: String) = if (isEs) es else en

        val subtitle = TextView(this).apply {
            text = tr("Selecciona la carpeta del juego (default.xbe) o tu archivo .iso",
                      "Select the game folder (default.xbe) or your .iso file")
            textSize = 14f
            setTextColor(Color.parseColor("#9AA4BF"))
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 24)
        }

        pathText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#D6DCEB"))
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#11141D"))
                cornerRadius = 16f
            }
        }

        statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, 12, 0, 20)
            gravity = Gravity.CENTER
        }

        val langToggle = makeButton(tr("Idioma / Language: ESPAÑOL", "Language / Idioma: ENGLISH"), Color.parseColor("#1E293B")).apply {
            setOnClickListener {
                val next = if (isEs) "en" else "es"
                prefs.edit().putString("menu_lang", next).apply()
                recreate()
            }
        }

        permBtn = makeButton(tr("Conceder permiso de almacenamiento", "Grant storage permission"), Color.parseColor("#D97706")).apply {
            setOnClickListener { requestStoragePermission() }
        }

        val folderBtn = makeButton(tr("Elegir Carpeta Extraída (.xbe)", "Choose Extracted Folder (.xbe)"), Color.parseColor("#2563EB")).apply {
            setOnClickListener {
                if (!hasStoragePermission()) {
                    requestStoragePermission()
                    return@setOnClickListener
                }
                pickFolderLauncher.launch(null)
            }
        }

        val isoBtn = makeButton(tr("Elegir Archivo ISO (.iso)", "Choose ISO File (.iso)"), Color.parseColor("#374151")).apply {
            setOnClickListener {
                if (!hasStoragePermission()) {
                    requestStoragePermission()
                    return@setOnClickListener
                }
                pickIsoLauncher.launch(arrayOf("*/*"))
            }
        }

        autoCheck = CheckBox(this).apply {
            text = tr("Iniciar automáticamente la próxima vez", "Auto-launch next time")
            setTextColor(Color.parseColor("#C8D0E4"))
            isChecked = prefs.getBoolean(KEY_AUTO_LAUNCH, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(KEY_AUTO_LAUNCH, checked).apply()
            }
        }

        playBtn = makeButton(tr("JUGAR", "PLAY"), Color.parseColor("#16A34A")).apply {
            textSize = 17f
            setOnClickListener {
                val p = prefs.getString(KEY_GAME_PATH, "") ?: ""
                if (isValidGamePath(p)) {
                    launchGame(p)
                }
            }
        }

        card.addView(title)
        card.addView(byline)
        card.addView(subtitle)
        card.addView(langToggle)
        card.addView(pathText)
        card.addView(statusText)
        card.addView(permBtn)
        card.addView(folderBtn)
        card.addView(isoBtn)
        card.addView(autoCheck)
        card.addView(playBtn)

        val cardLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            // Keep centered and comfortable on wide tablets & phones
            val maxW = (resources.displayMetrics.density * 520).toInt()
            width = minOf(resources.displayMetrics.widthPixels - 96, maxW)
        }
        container.addView(card, cardLp)
        root.addView(container)
        setContentView(root)
    }

    private fun makeButton(label: String, bgColor: Int): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 18f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 14
                bottomMargin = 6
            }
            setPadding(24, 24, 24, 24)
        }
    }

    private fun saveAndRefresh(path: String) {
        prefs.edit().putString(KEY_GAME_PATH, path).apply()
        refreshState()
    }

    private fun refreshState() {
        val hasPerm = hasStoragePermission()
        permBtn.visibility = if (hasPerm) View.GONE else View.VISIBLE

        val savedPath = prefs.getString(KEY_GAME_PATH, "") ?: ""
        if (savedPath.isEmpty()) {
            pathText.text = "Ninguna ruta seleccionada"
            statusText.text = "Elige la carpeta con default.xbe o un archivo .iso"
            statusText.setTextColor(Color.parseColor("#FBBF24"))
            playBtn.isEnabled = false
            playBtn.alpha = 0.45f
            return
        }

        pathText.text = savedPath
        val valid = hasPerm && isValidGamePath(savedPath)
        if (valid) {
            statusText.text = "Juego detectado y listo para iniciar"
            statusText.setTextColor(Color.parseColor("#4ADE80"))
            playBtn.isEnabled = true
            playBtn.alpha = 1.0f
        } else if (!hasPerm) {
            statusText.text = "Concede permiso de almacenamiento para acceder a la ruta"
            statusText.setTextColor(Color.parseColor("#FBBF24"))
            playBtn.isEnabled = false
            playBtn.alpha = 0.45f
        } else {
            statusText.text = "No se encontró default.xbe ni un .iso válido en esa ruta"
            statusText.setTextColor(Color.parseColor("#F87171"))
            playBtn.isEnabled = false
            playBtn.alpha = 0.45f
        }
    }

    private fun isValidGamePath(path: String): Boolean {
        if (path.isEmpty()) return false
        val f = File(path)
        if (!f.exists()) return false
        if (f.isFile) return path.lowercase().endsWith(".iso")
        if (f.isDirectory) {
            return File(f, "default.xbe").isFile ||
                File(f, "default_eur.xbe").isFile ||
                File(f, "default_jpn.xbe").isFile
        }
        return false
    }

    private fun launchGame(path: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(KEY_GAME_PATH, path)
        }
        startActivity(intent)
        finish()
    }

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                1001
            )
        }
    }

    private fun resolveTreeUri(uri: Uri): String? {
        val docId = DocumentsContract.getTreeDocumentId(uri) ?: return null
        return resolveDocId(docId)
    }

    private fun resolveDocumentUri(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        if (DocumentsContract.isDocumentUri(this, uri)) {
            val docId = DocumentsContract.getDocumentId(uri) ?: return null
            return resolveDocId(docId)
        }
        return null
    }

    private fun resolveDocId(docId: String): String? {
        val parts = docId.split(":", limit = 2)
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val rel = if (parts.size > 1) parts[1] else ""
        return if (volume.equals("primary", ignoreCase = true)) {
            val root = Environment.getExternalStorageDirectory().absolutePath
            if (rel.isEmpty()) root else "$root/$rel"
        } else {
            if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
        }
    }
}
