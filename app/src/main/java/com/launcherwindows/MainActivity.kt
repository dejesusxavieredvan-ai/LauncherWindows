package com.launcherwindows

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var main: WebView
    private val wins = HashMap<String, WebView>()
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var custom: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var pickKind = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)
        main = newWebView(true)
        // A ponte so existe na tela do launcher (arquivo local), nunca nos sites.
        main.addJavascriptInterface(Bridge(), "AndroidBridge")
        root.addView(main, FrameLayout.LayoutParams(-1, -1))
        main.loadUrl("file:///android_asset/launcher.html")
        try {
            Shizuku.addBinderReceivedListener { notifyJs("onSzChange()") }
            Shizuku.addBinderDeadListener { notifyJs("onSzChange()") }
            Shizuku.addRequestPermissionResultListener { _, _ -> notifyJs("onSzChange()") }
        } catch (_: Throwable) {}
        szRefresh()
    }

    override fun onResume() {
        super.onResume()
        szRefresh()
        if (::main.isInitialized) notifyJs("onAppResume()")
    }

    private fun notifyJs(js: String) {
        if (::main.isInitialized) main.post { main.evaluateJavascript("try{$js}catch(e){}", null) }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    // Pede ao Shizuku para reenviar a conexao (util quando o launcher abriu antes do Shizuku iniciar)
    private fun szRefresh() {
        try {
            val c = Class.forName("rikka.shizuku.ShizukuProvider")
            c.getMethod("requestBinderForNonProviderProcess", Context::class.java).invoke(null, this)
        } catch (_: Throwable) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(isMain: Boolean): WebView {
        val w = WebView(this)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = !isMain
            setSupportZoom(!isMain)
            builtInZoomControls = !isMain
            displayZoomControls = false
            if (!isMain) {
                userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
            }
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                val u = r?.url ?: return false
                val s = u.toString()
                if (isMain) {
                    if (s.startsWith("file:")) return false
                    openOutside(s); return true
                }
                if (s.startsWith("http")) return false
                openOutside(s); return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView?, cb: ValueCallback<Array<Uri>>?, p: FileChooserParams?): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    startActivityForResult(p!!.createIntent(), 7); true
                } catch (e: Exception) {
                    fileCb = null; false
                }
            }
            override fun onShowCustomView(view: View?, cb: CustomViewCallback?) {
                if (custom != null || view == null) { cb?.onCustomViewHidden(); return }
                custom = view; customCb = cb
                root.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
            override fun onHideCustomView() { hideCustom() }
        }
        if (!isMain) w.setBackgroundColor(Color.BLACK)
        return w
    }

    private fun hideCustom() {
        custom?.let { root.removeView(it) }
        custom = null
        customCb?.onCustomViewHidden()
        customCb = null
    }

    private fun openOutside(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
    }

    private fun uniq(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        while (f.exists()) { f = File(dir, "$base (copia $i)$ext"); i++ }
        return f
    }

    private fun runShizuku(cmd: String): String = try {
        if (!Shizuku.pingBinder()) {
            szRefresh()
            "erro: Shizuku não está conectado (serviço parado). Abra o Shizuku e inicie o serviço."
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            "erro: o launcher ainda não tem a permissão do Shizuku. Toque em Permitir Shizuku."
        } else {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val o = p.inputStream.bufferedReader().readText()
            val e = p.errorStream.bufferedReader().readText()
            p.waitFor()
            (o + e).trim()
        }
    } catch (t: Throwable) {
        "erro: " + (t.cause?.message ?: t.message)
    }

    private fun sendPick(kind: String, type: String, url: String) {
        main.post {
            main.evaluateJavascript(
                "onPicked(" + JSONObject.quote(kind) + "," + JSONObject.quote(type) + "," + JSONObject.quote(url) + ")", null
            )
        }
    }

    // Le a imagem/video escolhido, reduz e guarda em arquivo do app (sem limite do localStorage)
    private fun processPick(uri: Uri) {
        val kind = pickKind
        Thread {
            try {
                val type = contentResolver.getType(uri) ?: ""
                filesDir.listFiles()?.forEach { if (it.name.startsWith("pk_" + kind + "_")) it.delete() }
                val stamp = System.currentTimeMillis()
                if (type.startsWith("video") || type == "image/gif") {
                    val ext = if (type == "image/gif") "gif" else "mp4"
                    val f = File(filesDir, "pk_${kind}_$stamp.$ext")
                    contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                    sendPick(kind, if (ext == "gif") "img" else "vid", "file://" + f.absolutePath)
                } else {
                    val max = if (kind == "avatar") 480 else 1600
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var s = 1
                    while (bounds.outWidth / (s * 2) >= max && bounds.outHeight / (s * 2) >= max) s *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = s }
                    var bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
                        ?: throw Exception("imagem invalida")
                    val rot = try {
                        contentResolver.openInputStream(uri)!!.use {
                            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                        }
                    } catch (e: Exception) { 1 }
                    val deg = when (rot) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
                    if (deg != 0f) {
                        val m = Matrix(); m.postRotate(deg)
                        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    }
                    val f = File(filesDir, "pk_${kind}_$stamp.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    sendPick(kind, "img", "file://" + f.absolutePath)
                }
            } catch (t: Throwable) {
                runOnUiThread { toast("Erro ao carregar o arquivo: " + (t.message ?: "")) }
            }
        }.start()
    }

    inner class Bridge {
        // ---------- janelas de sites (WebView nativo dentro da janela) ----------
        @JavascriptInterface
        fun webOpen(id: String, url: String) = runOnUiThread {
            if (wins.containsKey(id)) return@runOnUiThread
            val v = newWebView(false)
            wins[id] = v
            v.visibility = View.INVISIBLE
            root.addView(v, FrameLayout.LayoutParams(1, 1))
            v.loadUrl(url)
        }

        @JavascriptInterface
        fun webPos(id: String, x: Int, y: Int, w: Int, h: Int, vis: Boolean) = runOnUiThread {
            val v = wins[id] ?: return@runOnUiThread
            val d = resources.displayMetrics.density
            val lp = FrameLayout.LayoutParams((w * d).toInt().coerceAtLeast(1), (h * d).toInt().coerceAtLeast(1))
            lp.leftMargin = (x * d).toInt()
            lp.topMargin = (y * d).toInt()
            v.layoutParams = lp
            v.visibility = if (vis) View.VISIBLE else View.INVISIBLE
        }

        @JavascriptInterface
        fun webClose(id: String) = runOnUiThread {
            wins.remove(id)?.let { root.removeView(it); it.destroy() }
        }

        @JavascriptInterface
        fun webReload(id: String) = runOnUiThread { wins[id]?.reload() }

        @JavascriptInterface
        fun webBack(id: String) = runOnUiThread { wins[id]?.let { if (it.canGoBack()) it.goBack() } }

        @JavascriptInterface
        fun openExternal(url: String) = runOnUiThread { openOutside(url) }

        // ---------- escolher foto/GIF/video (nativo) ----------
        @JavascriptInterface
        fun pick(kind: String, mime: String) = runOnUiThread {
            pickKind = kind
            val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
            if (mime == "any") {
                i.type = "*/*"
                i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            } else i.type = "image/*"
            try { startActivityForResult(Intent.createChooser(i, "Escolher"), 8) }
            catch (e: Exception) { toast("Não foi possível abrir a galeria") }
        }

        // ---------- apps do celular ----------
        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun apps(): String {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = HashSet<String>()
            val arr = JSONArray()
            packageManager.queryIntentActivities(i, 0)
                .map { Pair(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
                .filter { seen.add(it.first) }
                .sortedBy { it.second.lowercase() }
                .forEach { arr.put(JSONObject().put("p", it.first).put("n", it.second)) }
            return arr.toString()
        }

        @JavascriptInterface
        fun icon(pkg: String): String = try {
            val d = packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 72, 72)
            d.draw(Canvas(bmp))
            val o = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, o)
            Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
        } catch (e: Exception) { "" }

        @JavascriptInterface
        fun launch(pkg: String) = runOnUiThread {
            try {
                packageManager.getLaunchIntentForPackage(pkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(it)
                }
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun comp(pkg: String): String =
            packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToShortString() ?: ""

        // ---------- permissoes do launcher ----------
        @JavascriptInterface
        fun hasFiles(): Boolean =
            if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
            else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

        @JavascriptInterface
        fun askFiles() = runOnUiThread {
            var done = false
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                    done = true
                } catch (e: Exception) {}
                if (!done) try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); done = true
                } catch (e: Exception) {}
            } else {
                try {
                    requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 9)
                    done = true
                } catch (e: Exception) {}
            }
            if (!done) openSettingsInternal()
        }

        @JavascriptInterface
        fun openAppSettings() = runOnUiThread { openSettingsInternal() }

        @JavascriptInterface
        fun askHome() = runOnUiThread {
            try { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
            catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun permInfo(): String {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val home = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
            return JSONObject().put("files", hasFiles()).put("home", home).put("sdk", Build.VERSION.SDK_INT).toString()
        }

        // ---------- arquivos reais do celular ----------
        @JavascriptInterface
        fun fsRoots(): String {
            val arr = JSONArray()
            arr.put(JSONObject().put("n", "Armazenamento interno").put("p", Environment.getExternalStorageDirectory().absolutePath))
            File("/storage").listFiles()?.forEach {
                if (it.name != "emulated" && it.name != "self" && it.canRead())
                    arr.put(JSONObject().put("n", it.name).put("p", it.absolutePath))
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun fsLs(path: String): String {
            val list = File(path).listFiles() ?: return JSONObject().put("ok", false).toString()
            val arr = JSONArray()
            list.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })).forEach {
                arr.put(
                    JSONObject().put("n", it.name).put("d", it.isDirectory)
                        .put("s", if (it.isFile) it.length() else 0L).put("m", it.lastModified())
                )
            }
            return JSONObject().put("ok", true).put("items", arr).toString()
        }

        @JavascriptInterface
        fun fsMk(path: String): Boolean = try { File(path).mkdirs() } catch (e: Exception) { false }

        @JavascriptInterface
        fun fsRen(from: String, to: String): Boolean = try { File(from).renameTo(File(to)) } catch (e: Exception) { false }

        @JavascriptInterface
        fun fsDel(path: String): Boolean = try { File(path).deleteRecursively() } catch (e: Exception) { false }

        @JavascriptInterface
        fun fsCopy(from: String, toDir: String): Boolean = try {
            val s = File(from)
            val d = uniq(File(toDir), s.name)
            if (s.isDirectory) s.copyRecursively(d) else { s.copyTo(d); true }
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun fsMove(from: String, toDir: String): Boolean = try {
            val s = File(from)
            val d = uniq(File(toDir), s.name)
            if (s.renameTo(d)) true else {
                val ok = if (s.isDirectory) s.copyRecursively(d) else { s.copyTo(d); true }
                if (ok) s.deleteRecursively()
                ok
            }
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun fsOpen(path: String) = runOnUiThread {
            try {
                val f = File(path)
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fp", f)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
                val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (e: Exception) { toast("Nenhum app para abrir este arquivo") }
        }

        // ---------- informacoes reais do aparelho ----------
        @JavascriptInterface
        fun storage(): String {
            val st = StatFs(Environment.getDataDirectory().path)
            return JSONObject().put("t", st.totalBytes).put("f", st.availableBytes).toString()
        }

        @JavascriptInterface
        fun ram(): String {
            val mi = ActivityManager.MemoryInfo()
            (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            return JSONObject().put("t", mi.totalMem).put("a", mi.availMem).toString()
        }

        @JavascriptInterface
        fun cpuStat(): String = try {
            File("/proc/stat").bufferedReader().use { it.readLine() ?: "" }
        } catch (e: Exception) { "" }

        // ---------- painel rapido / sistema ----------
        @JavascriptInterface
        fun battery(): String {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lv = i?.getIntExtra("level", -1) ?: -1
            val sc = i?.getIntExtra("scale", 100) ?: 100
            val st = i?.getIntExtra("status", 0) ?: 0
            val tp = i?.getIntExtra("temperature", 0) ?: 0
            val vt = i?.getIntExtra("voltage", 0) ?: 0
            return JSONObject().put("level", if (lv >= 0 && sc > 0) lv * 100 / sc else -1)
                .put("temp", tp / 10.0).put("volt", vt).put("charging", st == 2 || st == 5).toString()
        }

        @JavascriptInterface
        fun qsState(): String {
            val o = JSONObject()
            o.put("wifi", try { (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled } catch (e: Throwable) { false })
            o.put("bt", try { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.isEnabled ?: false } catch (e: Throwable) { false })
            o.put("data", try { Settings.Global.getInt(contentResolver, "mobile_data", 1) == 1 } catch (e: Throwable) { true })
            o.put("air", try { Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 } catch (e: Throwable) { false })
            o.put("bright", try { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) } catch (e: Throwable) { 128 })
            o.put("auto", try { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1 } catch (e: Throwable) { false })
            o.put("night", (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
            return o.toString()
        }

        @JavascriptInterface
        fun openSys(n: String) = runOnUiThread {
            try {
                val i = when (n) {
                    "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
                    "bt" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    "data" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    "air" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
                    "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
                    "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
                    "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                    "notif" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    "camera" -> Intent("android.media.action.STILL_IMAGE_CAMERA")
                    else -> Intent(Settings.ACTION_SETTINGS)
                }
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (e: Exception) { toast("Não foi possível abrir") }
        }

        @JavascriptInterface
        fun setBright(v: Int): Boolean = try {
            if (Settings.System.canWrite(this@MainActivity)) {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, v.coerceIn(1, 255))
                true
            } else false
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun setAutoBright(on: Boolean): Boolean = try {
            if (Settings.System.canWrite(this@MainActivity)) {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, if (on) 1 else 0)
                true
            } else false
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun askWrite() = runOnUiThread {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun getVol(): String {
            val a = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return JSONObject().put("v", a.getStreamVolume(AudioManager.STREAM_MUSIC))
                .put("max", a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toString()
        }

        @JavascriptInterface
        fun setVol(v: Int) {
            try {
                (getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun torch(on: Boolean): Boolean = try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            if (id == null) false else { cm.setTorchMode(id, on); true }
        } catch (e: Throwable) { false }

        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun about(): String {
            val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
            return JSONObject().put("model", Build.MODEL).put("brand", Build.MANUFACTURER)
                .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT).put("ver", v).toString()
        }

        // ---------- Shizuku ----------
        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun szInstalled(): Boolean = try {
            packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun szRefresh() = runOnUiThread { this@MainActivity.szRefresh() }

        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun szInfo(): String {
            val o = JSONObject()
            val inst = try { packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true } catch (e: Exception) { false }
            var bind = false
            var perm = false
            var ver = -1
            var uid = -1
            var rat = false
            try { bind = Shizuku.pingBinder() } catch (t: Throwable) { o.put("err", t.message ?: "") }
            if (bind) {
                try {
                    ver = Shizuku.getVersion()
                    uid = Shizuku.getUid()
                    perm = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    rat = Shizuku.shouldShowRequestPermissionRationale()
                } catch (t: Throwable) { o.put("err", t.message ?: "") }
            }
            return o.put("installed", inst).put("binder", bind).put("perm", perm)
                .put("ver", ver).put("uid", uid).put("rat", rat).toString()
        }

        @JavascriptInterface
        fun szState(): String = try {
            if (!Shizuku.pingBinder()) "off"
            else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) "ok"
            else "ask"
        } catch (t: Throwable) { "off" }

        @JavascriptInterface
        fun szAsk() = runOnUiThread {
            try {
                if (!Shizuku.pingBinder()) {
                    this@MainActivity.szRefresh()
                    toast("O Shizuku não está ativo. Inicie o serviço no app Shizuku (ou use Iniciar com root).")
                } else if (Shizuku.isPreV11()) {
                    toast("Versão antiga do Shizuku. Atualize o app Shizuku.")
                } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    toast("O launcher já tem a permissão do Shizuku.")
                } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                    toast("Permissão negada antes. Abra o app Shizuku e libere o Launcher Windows na lista de apps.")
                } else {
                    Shizuku.requestPermission(11)
                }
            } catch (t: Throwable) {
                toast("Erro no Shizuku: " + (t.message ?: t.toString()))
            }
        }

        @JavascriptInterface
        fun sh(id: String, cmd: String) {
            Thread {
                val out = runShizuku(cmd)
                main.post {
                    main.evaluateJavascript("onSh(" + JSONObject.quote(id) + "," + JSONObject.quote(out) + ")", null)
                }
            }.start()
        }

        @JavascriptInterface
        fun su(id: String, cmd: String) {
            Thread {
                val out = try {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
                    val o = p.inputStream.bufferedReader().readText()
                    val e = p.errorStream.bufferedReader().readText()
                    p.waitFor()
                    (o + e).trim()
                } catch (t: Throwable) {
                    "erro: sem acesso root (" + (t.message ?: "") + ")"
                }
                main.post {
                    main.evaluateJavascript("onSh(" + JSONObject.quote(id) + "," + JSONObject.quote(out) + ")", null)
                }
            }.start()
        }
    }

    private fun openSettingsInternal() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 7) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data))
            fileCb = null
        } else if (req == 8) {
            val u = data?.data
            if (res == RESULT_OK && u != null) processPick(u)
        } else super.onActivityResult(req, res, data)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (custom != null) { hideCustom(); return }
        for (v in wins.values) {
            if (v.visibility == View.VISIBLE && v.canGoBack()) { v.goBack(); return }
        }
        moveTaskToBack(true)
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onDestroy() {
        wins.values.forEach { it.destroy() }
        main.destroy()
        super.onDestroy()
    }
}
