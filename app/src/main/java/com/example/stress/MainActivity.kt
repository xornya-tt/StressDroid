package com.example.stress

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: StressRenderer
    private lateinit var info: TextView

    private val typeNames = listOf("Circle", "Square", "Triangle", "Box", "Monkey", "Teapot", "Water", "Sphere", "Cylinder")
    private val pickModelCode = 42

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /** Logarithmic slider mapping [lo, hi] <-> 0..1000 */
    private fun logToProgress(v: Int, lo: Int, hi: Int) =
        (ln(v.toDouble() / lo) / ln(hi.toDouble() / lo) * 1000).roundToInt().coerceIn(0, 1000)
    private fun progressToLog(p: Int, lo: Int, hi: Int) =
        (lo * exp(ln(hi.toDouble() / lo) * p / 1000)).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        }
        renderer = StressRenderer { text -> runOnUiThread { info.text = text } }
        glView.setRenderer(renderer)

        info = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            setBackgroundColor(0x88000000.toInt())
        }

        val panel = buildPanel().apply { visibility = View.GONE }
        val gear = Button(this).apply {
            text = "\u2699"
            setOnClickListener {
                panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(gear, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(panel, LinearLayout.LayoutParams(dp(320), WRAP_CONTENT))
        }
        val root = FrameLayout(this)
        root.addView(glView, MATCH_PARENT, MATCH_PARENT)
        root.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
        setContentView(root)
    }

    // ---------------------------------------------------------------- panel helpers
    private fun label(t: String) = TextView(this).apply {
        text = t; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
    }

    private fun section(col: LinearLayout, title: String) {
        col.addView(label(title).apply {
            setTextColor(0xFFFFD54F.toInt()); textSize = 14f
            setPadding(0, dp(12), 0, dp(2))
        })
    }

    private fun toggle(col: LinearLayout, title: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        col.addView(CheckBox(this).apply {
            text = title; setTextColor(0xFFFFFFFF.toInt())
            isChecked = get()
            setOnCheckedChangeListener { _, on -> set(on) }
        })
    }

    /** A button that cycles through [options]; [allowed] can veto an option (it is skipped). */
    private fun cycle(col: LinearLayout, title: String, options: List<String>, get: () -> Int, set: (Int) -> Unit,
                      allowed: (Int) -> Boolean = { true }) {
        val b = Button(this)
        fun refresh() { b.text = "$title: ${options[get()]}" }
        refresh()
        b.setOnClickListener {
            var i = get()
            for (k in 1..options.size) {
                val n = (i + k) % options.size
                if (allowed(n)) { i = n; break }
            }
            set(i); refresh()
        }
        col.addView(b)
    }

    private fun logSlider(col: LinearLayout, title: String, lo: Int, hi: Int, initial: Int, commit: (Int) -> Unit) {
        val l = label("$title: $initial")
        col.addView(l)
        col.addView(SeekBar(this).apply {
            max = 1000; progress = logToProgress(initial, lo, hi)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) l.text = "$title: ${progressToLog(p, lo, hi)}"
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { commit(progressToLog(s.progress, lo, hi)) }
            })
        })
    }

    private fun action(col: LinearLayout, title: String, run: () -> Unit) {
        col.addView(Button(this).apply { text = title; setOnClickListener { run() } })
    }

    // ---------------------------------------------------------------- panel
    private fun buildPanel(): View {
        val st = renderer.s
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        section(col, "Scene")
        val mapBtn = Button(this)
        fun mapLabel() = "Map: " + MapType.values()[renderer.mapIndex].title
        mapBtn.text = mapLabel()
        mapBtn.setOnClickListener { renderer.setMap((renderer.mapIndex + 1) % MapType.values().size); mapBtn.text = mapLabel() }
        col.addView(mapBtn)
        logSlider(col, "Count per type", 100, 400_000, renderer.count) { renderer.setCount(it) }
        toggle(col, "Object motion", { st.motion }, { st.motion = it })
        toggle(col, "Frustum culling", { st.culling }, { st.culling = it })
        toggle(col, "LOD (distance detail)", { st.lod }, { st.lod = it })
        toggle(col, "Procedural textures (triplanar)", { st.textures }, { st.textures = it })

        section(col, "Light and atmosphere")
        toggle(col, "Shadows", { st.shadows }, { st.shadows = it })
        toggle(col, "Cascaded shadows (3 cascades)", { st.cascades }, { st.cascades = it })
        toggle(col, "Sky", { st.sky }, { st.sky = it })
        toggle(col, "Fog", { st.fog }, { st.fog = it })
        toggle(col, "Water reflections", { st.reflections }, { st.reflections = it })
        toggle(col, "Bloom", { st.bloom }, { st.bloom = it })

        section(col, "GPU load")
        val resVals = listOf(.5f, .75f, 1f, 1.5f, 2f)
        cycle(col, "Render resolution", listOf("50%", "75%", "100%", "150%", "200%"),
            { resVals.indexOfFirst { it == st.resScale }.coerceAtLeast(2) }, { st.resScale = resVals[it] })
        val msaaVals = listOf(0, 2, 4, 8)
        cycle(col, "MSAA", listOf("Off", "2x", "4x", "8x"),
            { msaaVals.indexOf(st.msaa).coerceAtLeast(0) }, { st.msaa = msaaVals[it] },
            allowed = { it == 0 || msaaVals[it] <= renderer.maxSamples })
        cycle(col, "Heavy fragment shader", listOf("Off", "Light (16 it.)", "Medium (64 it.)", "Extreme (256 it.)"),
            { st.heavy }, { st.heavy = it })

        section(col, "Particles")
        cycle(col, "Mode", listOf("Off", "Vertex shader", "Compute (ES 3.1)"),
            { st.partMode }, { st.partMode = it },
            allowed = { it != 2 || renderer.computeOk })
        logSlider(col, "Particles", 1_000, 1_000_000, st.partCount) { st.partCount = it }

        section(col, "CPU load")
        val physVals = listOf(0, 100, 500, 1000, 2000, 5000, 10000, 20000, 50000)
        cycle(col, "Physics bodies", physVals.map { if (it == 0) "Off" else it.toString() },
            { physVals.indexOf(st.physics).coerceAtLeast(0) }, { st.physics = physVals[it] })

        section(col, "Visible share by type")
        typeNames.forEachIndexed { i, name ->
            val l = label("$name: ${(renderer.typeFraction(i) * 100).roundToInt()}%")
            col.addView(l)
            col.addView(SeekBar(this).apply {
                max = 100
                progress = (renderer.typeFraction(i) * 100).roundToInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        l.text = "$name: $p%"
                        if (fromUser) renderer.setTypeFraction(i, p / 100f)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }

        section(col, "Custom model (replaces Monkey)")
        action(col, "Load OBJ / GLB...") { pickModel() }
        action(col, "Back to built-in monkey") { renderer.resetCustomModel(); toast("Built-in monkey restored") }

        section(col, "Results")
        action(col, "Save result (CSV)") { saveResult() }
        action(col, "Show saved results") { showResults() }
        action(col, "Device info") { dialog("Device info", deviceText()) }

        val maxH = (resources.displayMetrics.heightPixels * .7f).toInt()
        return MaxHeightScrollView(this, maxH).apply {
            setBackgroundColor(0xDD000000.toInt())
            addView(col)
        }
    }

    private class MaxHeightScrollView(ctx: Context, private val maxH: Int) : ScrollView(ctx) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
    }

    // ---------------------------------------------------------------- results and info
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun dialog(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).show()
    }

    private fun deviceName() = "${Build.MANUFACTURER} ${Build.MODEL}"

    private fun deviceText() = "Device: ${deviceName()}\nAndroid: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
        renderer.deviceInfo

    private fun resultsFile(): File = File(getExternalFilesDir(null) ?: filesDir, "stress_results.csv")

    private fun saveResult() {
        val st = renderer.stats()
        if (st.frames < 30) { toast("Not enough frames measured yet, wait a few seconds"); return }
        try {
            val f = resultsFile()
            val fresh = !f.exists() || f.length() == 0L
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText((if (fresh) renderer.csvHeader() + "\n" else "") + renderer.csvLine(time, deviceName()) + "\n")
            toast("Saved: avg %.1f FPS, 1%% low %.1f FPS (last %d frames)\n%s"
                .format(Locale.US, st.avgFps, st.low1Fps, st.frames, f.absolutePath))
        } catch (e: Exception) {
            toast("Could not save: ${e.message}")
        }
    }

    private fun showResults() {
        val f = resultsFile()
        if (!f.exists()) { dialog("Saved results", "Nothing saved yet. Use \"Save result (CSV)\".\n\nFile: ${f.absolutePath}"); return }
        val lines = f.readLines()
        val head = lines.firstOrNull() ?: ""
        val cols = head.split(',')
        val shown = lines.drop(1).takeLast(15).joinToString("\n\n") { line ->
            val v = line.split(',')
            fun g(name: String) = v.getOrNull(cols.indexOf(name)) ?: "?"
            "${g("time")}  ${g("map")}\n${g("gpu")}\navg ${g("avg_fps")} | 1% low ${g("low1_fps")} | min ${g("min_fps")} FPS\n" +
                "n/type ${g("count_per_type")}, drawn ${g("instances_drawn")} inst, res x${g("res_scale")}, MSAA ${g("msaa")}"
        }
        dialog("Saved results (last 15 of ${lines.size - 1})", "$shown\n\nFile: ${f.absolutePath}")
    }

    // ---------------------------------------------------------------- model picker
    private fun pickModel() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, pickModelCode)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickModelCode || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        toast("Loading model...")
        Thread {
            try {
                var name = uri.lastPathSegment ?: ""
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
                }
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val mesh = ModelLoader.load(bytes, name)
                renderer.setCustomModel(mesh)
                runOnUiThread { toast("Loaded $name: ${mesh.vertices.size / 6} vertices, ${mesh.indices.size / 3} triangles") }
            } catch (e: Throwable) {
                runOnUiThread { toast("Could not load model: ${e.message ?: e.javaClass.simpleName}") }
            }
        }.start()
    }

    override fun onPause() { super.onPause(); glView.onPause() }
    override fun onResume() { super.onResume(); glView.onResume() }
}
