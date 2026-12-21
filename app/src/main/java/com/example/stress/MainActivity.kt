package com.example.stress

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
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
    private lateinit var ui: Ui

    private lateinit var hud: LinearLayout
    private lateinit var fpsText: TextView
    private lateinit var detailText: TextView
    private lateinit var bottom: LinearLayout
    private lateinit var sheet: LinearLayout
    private lateinit var overlay: FrameLayout

    private var benchRunning = false
    private var benchTitle: TextView? = null
    private var benchBar: ProgressBar? = null
    private var benchGraph: GraphView? = null
    private var plan = Benchmark.score

    private val typeNames = listOf("Круги", "Квадраты", "Треугольники", "Кубы", "Обезьяны", "Чайники", "Вода", "Сферы", "Цилиндры")
    private val mapNames = listOf("Город", "Остров", "Подземелье", "Озеро", "Порт", "Горы", "Лес", "Космос", "Пустыня", "Внутри ПК")
    private val pickModelCode = 42

    /** Logarithmic slider mapping [lo, hi] <-> 0..1000 */
    private fun logToProgress(v: Int, lo: Int, hi: Int) =
        (ln(v.toDouble() / lo) / ln(hi.toDouble() / lo) * 1000).roundToInt().coerceIn(0, 1000)
    private fun progressToLog(p: Int, lo: Int, hi: Int) =
        (lo * exp(ln(hi.toDouble() / lo) * p / 1000)).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = Ui(this)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        }
        renderer = StressRenderer { fps, text -> runOnUiThread { showStats(fps, text) } }
        renderer.onBenchProgress = { i, p, series -> runOnUiThread { showProgress(i, p, series) } }
        renderer.onBenchDone = { r, error -> runOnUiThread { finishBenchmark(r, error) } }
        glView.setRenderer(renderer)

        val root = FrameLayout(this)
        root.addView(glView, MATCH_PARENT, MATCH_PARENT)

        hud = ui.column(12).apply { background = ui.round(0xB3101318.toInt(), 18) }
        fpsText = ui.text("– FPS", 30f, Ui.TEXT, true)
        detailText = ui.text("Загрузка сцены…", 12f, Ui.MUTED)
        hud.addView(fpsText)
        hud.addView(detailText)
        root.addView(hud, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
            setMargins(ui.dp(12), ui.dp(32), ui.dp(12), 0)
        })

        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ui.button("Настройки") { openSheet() }, ui.params(0, weight = 1f))
            addView(ui.button("Запустить тест", primary = true) { chooseTest() }, ui.params(0, weight = 1.4f, left = 10))
        }
        root.addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(16))
        })

        sheet = ui.column().apply {
            background = ui.topRound(Ui.BG, 24)
            isClickable = true
            visibility = View.GONE
        }
        val sheetHeight = (resources.displayMetrics.heightPixels * .62f).toInt()
        root.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, sheetHeight, Gravity.BOTTOM))

        overlay = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(overlay, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun showStats(fps: Float?, text: String) {
        if (fps != null) fpsText.text = "%.1f FPS".format(Locale.US, fps)
        detailText.text = text
    }

    // ---------------------------------------------------------------- settings sheet
    private fun openSheet(tab: Int = 0) {
        sheet.removeAllViews()
        sheet.visibility = View.VISIBLE
        bottom.visibility = View.GONE
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), 0)
            addView(ui.text("Настройки", 20f, Ui.TEXT, true), ui.params(0, weight = 1f))
            addView(ui.button("Готово") { closeSheet() }, ui.params(WRAP_CONTENT))
        }
        sheet.addView(head, ui.params())

        val tabs = ui.column().apply { setPadding(ui.dp(16), 0, ui.dp(16), 0) }
        val content = ui.column().apply { setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(24)) }
        val scroll = ScrollView(this).apply { addView(content) }
        val builders = listOf<(LinearLayout) -> Unit>(::sceneTab, ::graphicsTab, ::loadTab, ::resultsTab)
        fun show(i: Int) { content.removeAllViews(); builders[i](content); scroll.scrollTo(0, 0) }
        ui.chips(tabs, null, listOf("Сцена", "Графика", "Нагрузка", "Результаты"), tab) { show(it) }
        sheet.addView(tabs, ui.params(top = 4))
        sheet.addView(scroll, ui.params(h = 0, weight = 1f, top = 4))
        show(tab)
    }

    private fun closeSheet() {
        sheet.visibility = View.GONE
        bottom.visibility = View.VISIBLE
    }

    private fun sceneTab(col: LinearLayout) {
        val st = renderer.s
        val map = ui.card(col, "КАРТА")
        ui.chips(map, null, mapNames, renderer.mapIndex) { renderer.setMap(it) }
        ui.slider(map, "Объектов каждого типа", 1000, logToProgress(renderer.count, 100, 400_000),
            { progressToLog(it, 100, 400_000).toString() }, live = false) { renderer.setCount(progressToLog(it, 100, 400_000)) }

        val opt = ui.card(col, "ОБЪЕКТЫ")
        ui.switch(opt, "Движение", st.motion) { st.motion = it }
        ui.switch(opt, "Отсечение невидимого", st.culling) { st.culling = it }
        ui.switch(opt, "Упрощение вдали (LOD)", st.lod) { st.lod = it }
        ui.switch(opt, "Текстуры", st.textures) { st.textures = it }

        val share = ui.card(col, "ДОЛЯ ВИДИМЫХ ПО ТИПАМ")
        typeNames.forEachIndexed { i, name ->
            ui.slider(share, name, 100, (renderer.typeFraction(i) * 100).roundToInt(), { "$it%" }, live = true) {
                renderer.setTypeFraction(i, it / 100f)
            }
        }

        val model = ui.card(col, "СВОЯ МОДЕЛЬ (ВМЕСТО ОБЕЗЬЯНЫ)")
        model.addView(ui.button("Загрузить OBJ / GLB") { pickModel() }, ui.params(top = 8))
        model.addView(ui.button("Вернуть обезьяну") {
            renderer.resetCustomModel(); toast("Обезьяна возвращена")
        }, ui.params(top = 8))
    }

    private fun graphicsTab(col: LinearLayout) {
        val st = renderer.s
        val light = ui.card(col, "СВЕТ И АТМОСФЕРА")
        ui.switch(light, "Тени", st.shadows) { st.shadows = it }
        ui.switch(light, "Каскадные тени", st.cascades) { st.cascades = it }
        ui.switch(light, "Небо", st.sky) { st.sky = it }
        ui.switch(light, "Туман", st.fog) { st.fog = it }
        ui.switch(light, "Отражения на воде", st.reflections) { st.reflections = it }
        ui.switch(light, "Свечение (bloom)", st.bloom) { st.bloom = it }

        val q = ui.card(col, "КАЧЕСТВО")
        val res = listOf(.5f, .75f, 1f, 1.5f, 2f)
        ui.chips(q, "Разрешение рендера", listOf("50%", "75%", "100%", "150%", "200%"),
            res.indexOf(st.resScale).coerceAtLeast(0)) { st.resScale = res[it] }
        val msaa = listOf(0, 2, 4, 8)
        ui.chips(q, "Сглаживание MSAA", listOf("Нет", "2x", "4x", "8x"), msaa.indexOf(st.msaa).coerceAtLeast(0),
            allowed = { it == 0 || msaa[it] <= renderer.maxSamples }) { st.msaa = msaa[it] }
        ui.chips(q, "Тяжёлый пиксельный шейдер", listOf("Нет", "Лёгкий", "Средний", "Экстрим"), st.heavy) { st.heavy = it }
    }

    private fun loadTab(col: LinearLayout) {
        val st = renderer.s
        val part = ui.card(col, "ЧАСТИЦЫ")
        ui.chips(part, "Режим", listOf("Нет", "Вершинный шейдер", "Compute"), st.partMode,
            allowed = { it != 2 || renderer.computeOk }) { st.partMode = it }
        ui.slider(part, "Количество", 1000, logToProgress(st.partCount, 1_000, 1_000_000),
            { progressToLog(it, 1_000, 1_000_000).toString() }, live = false) {
            st.partCount = progressToLog(it, 1_000, 1_000_000)
        }
        val cpu = ui.card(col, "ПРОЦЕССОР")
        val bodies = listOf(0, 100, 500, 1000, 2000, 5000, 10000, 20000, 50000)
        ui.chips(cpu, "Тел в физике", bodies.map { if (it == 0) "Нет" else it.toString() },
            bodies.indexOf(st.physics).coerceAtLeast(0)) { st.physics = bodies[it] }
    }

    private fun resultsTab(col: LinearLayout) {
        val c = ui.card(col, "ЗАМЕРЫ")
        c.addView(ui.button("Сохранить текущий замер") { saveResult() }, ui.params(top = 8))
        c.addView(ui.button("Сохранённые замеры") { showResults() }, ui.params(top = 8))
        c.addView(ui.button("История тестов в баллах") { showScores() }, ui.params(top = 8))
        c.addView(ui.button("Об устройстве") { dialog("Об устройстве", deviceText()) }, ui.params(top = 8))
    }

    // ---------------------------------------------------------------- benchmark
    private fun chooseTest() {
        AlertDialog.Builder(this).setTitle("Какой тест?")
            .setItems(arrayOf<CharSequence>("Тест на баллы (около минуты)", "Троттлинг (5 минут, телефон нагреется)")) { _, i ->
                startBenchmark(if (i == 0) Benchmark.score else Benchmark.throttle)
            }.show()
    }

    private fun startBenchmark(chosen: BenchPlan) {
        if (benchRunning) return
        plan = chosen
        benchRunning = true
        closeSheet()
        hud.visibility = View.GONE
        bottom.visibility = View.GONE

        overlay.removeAllViews()
        overlay.setBackgroundColor(0)
        overlay.isClickable = true
        overlay.visibility = View.VISIBLE
        val box = ui.column(16).apply { background = ui.round(Ui.BG, 20) }
        benchTitle = ui.text("Подготовка…", 17f, Ui.TEXT, true)
        box.addView(benchTitle)
        val bar = ui.bar(0f) as ProgressBar
        benchBar = bar
        box.addView(bar, ui.params(top = 10))
        benchGraph = null
        if (plan.throttle) {
            val graph = GraphView(this, plan.points)
            benchGraph = graph
            box.addView(graph, ui.params(h = ui.dp(90), top = 10))
        }
        val length = if (plan.throttle) "5 минут" else "около ${plan.totalS.toInt()} секунд"
        box.addView(ui.text("Идёт $length. Не сворачивайте приложение.", 12f, Ui.MUTED), ui.params(top = 6))
        box.addView(ui.button(if (plan.throttle) "Остановить" else "Отмена") { renderer.cancelBenchmark() }, ui.params(top = 12))
        overlay.addView(box, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(16))
        })
        renderer.startBenchmark(plan)
    }

    private fun showProgress(index: Int, part: Float, series: FloatArray) {
        val n = plan.tests.size
        val now = if (series.isEmpty()) "" else "  ·  %.1f FPS".format(Locale.US, series.last())
        benchTitle?.text = if (plan.throttle) "Троттлинг  ${(part * 100).roundToInt()}%$now"
            else "${index + 1}/$n  ${plan.tests[index].title}"
        benchBar?.progress = ((index + part) / n * 1000).roundToInt()
        benchGraph?.values = series
    }

    private fun finishBenchmark(report: BenchReport?, error: String?) {
        benchRunning = false
        benchTitle = null; benchBar = null; benchGraph = null
        hud.visibility = View.VISIBLE
        fpsText.text = "– FPS"
        if (report == null) {
            closeOverlay()
            if (error != null) dialog("Тест прерван", error)
            return
        }
        saveScore(report)
        showReport(report)
    }

    private fun showReport(r: BenchReport) {
        overlay.removeAllViews()
        overlay.setBackgroundColor(Ui.BG)
        hud.visibility = View.GONE
        val col = ui.column(20)
        col.addView(ui.text(if (r.throttle) "Стабильность" else "Результат", 16f, Ui.MUTED), ui.params(top = 24))
        col.addView(ui.text(if (r.throttle) "${r.stability}%" else r.total.toString(), 64f, Ui.ACCENT, true))
        val note = if (r.throttle) "худший отрезок к лучшему" + (if (r.partial) "  ·  тест остановлен раньше" else "")
            else "баллов"
        col.addView(ui.text("$note  ·  рендер ${r.width}x${r.height}", 13f, Ui.MUTED))
        for (t in r.tests) {
            val c = ui.card(col)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ui.text(t.title, 15f), ui.params(0, weight = 1f))
                if (!r.throttle) addView(ui.text(t.score.toString(), 15f, Ui.TEXT, true), ui.params(WRAP_CONTENT))
            }
            c.addView(row)
            val graph = GraphView(this, t.series.size)
            graph.values = t.series
            c.addView(graph, ui.params(h = ui.dp(if (r.throttle) 180 else 70), top = 8))
            c.addView(ui.text("средний %.1f FPS  ·  1%% low %.1f".format(Locale.US, t.fps, t.low1), 12f, Ui.MUTED), ui.params(top = 4))
        }
        col.addView(ui.button("Поделиться картинкой") { shareImage(r) }, ui.params(top = 16))
        col.addView(ui.button("Поделиться текстом") { share(r) }, ui.params(top = 8))
        col.addView(ui.button("Закрыть", primary = true) { closeOverlay() }, ui.params(top = 8))
        overlay.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun closeOverlay() {
        overlay.visibility = View.GONE
        overlay.removeAllViews()
        hud.visibility = View.VISIBLE
        bottom.visibility = View.VISIBLE
    }

    private fun share(r: BenchReport) {
        val head = if (r.throttle) "стабильность ${r.stability}%" else "${r.total} баллов"
        val text = "StressDroid: $head на ${deviceName()}\n" +
            r.tests.joinToString("\n") { "%s: %.1f FPS".format(Locale.US, it.title, it.fps) }
        val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        startActivity(Intent.createChooser(i, "Поделиться"))
    }

    private fun shareImage(r: BenchReport) {
        try {
            val gpu = renderer.deviceInfo.lineSequence().first().removePrefix("GPU: ")
            val uri = ResultImage.save(this, r, deviceName(), gpu, now())
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("result", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Поделиться картинкой"))
        } catch (e: Throwable) {
            toast("Не удалось создать картинку: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ---------------------------------------------------------------- results and info
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun dialog(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).show()
    }

    private fun deviceName() = "${Build.MANUFACTURER} ${Build.MODEL}"

    private fun deviceText() = "Device: ${deviceName()}\nAndroid: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
        renderer.deviceInfo

    private fun dataFile(name: String): File = File(getExternalFilesDir(null) ?: filesDir, name)
    private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    private fun saveScore(r: BenchReport) {
        try {
            val what = if (r.throttle) "троттлинг: стабильность ${r.stability}%" + (if (r.partial) " (неполный)" else "")
                else "${r.total} баллов"
            dataFile("stress_scores.txt").appendText("${now()}  $what  (${r.width}x${r.height})\n")
        } catch (e: Exception) {
            toast("Не удалось сохранить: ${e.message}")
        }
    }

    private fun showScores() {
        val f = dataFile("stress_scores.txt")
        dialog("История тестов", if (f.exists()) f.readLines().takeLast(20).reversed().joinToString("\n") else "Тест ещё не запускался.")
    }

    private fun saveResult() {
        val st = renderer.stats()
        if (st.frames < 30) { toast("Мало кадров, подождите пару секунд"); return }
        try {
            val f = dataFile("stress_results.csv")
            val fresh = !f.exists() || f.length() == 0L
            f.appendText((if (fresh) renderer.csvHeader() + "\n" else "") + renderer.csvLine(now(), deviceName()) + "\n")
            toast("Сохранено: средний %.1f FPS, 1%% low %.1f\n%s".format(Locale.US, st.avgFps, st.low1Fps, f.absolutePath))
        } catch (e: Exception) {
            toast("Не удалось сохранить: ${e.message}")
        }
    }

    private fun showResults() {
        val f = dataFile("stress_results.csv")
        if (!f.exists()) { dialog("Замеры", "Пока ничего не сохранено.\n\nФайл: ${f.absolutePath}"); return }
        val lines = f.readLines()
        val cols = (lines.firstOrNull() ?: "").split(',')
        val shown = lines.drop(1).takeLast(15).joinToString("\n\n") { line ->
            val v = line.split(',')
            fun g(name: String) = v.getOrNull(cols.indexOf(name)) ?: "?"
            "${g("time")}  ${g("map")}\n${g("gpu")}\navg ${g("avg_fps")} | 1% low ${g("low1_fps")} | min ${g("min_fps")} FPS\n" +
                "n/type ${g("count_per_type")}, drawn ${g("instances_drawn")} inst, res x${g("res_scale")}, MSAA ${g("msaa")}"
        }
        dialog("Замеры (последние 15)", "$shown\n\nФайл: ${f.absolutePath}")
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
        toast("Загружаю модель…")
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
                runOnUiThread { toast("$name: ${mesh.vertices.size / 6} вершин, ${mesh.indices.size / 3} треугольников") }
            } catch (e: Throwable) {
                runOnUiThread { toast("Не удалось загрузить: ${e.message ?: e.javaClass.simpleName}") }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            benchRunning -> renderer.cancelBenchmark()
            overlay.visibility == View.VISIBLE -> closeOverlay()
            sheet.visibility == View.VISIBLE -> closeSheet()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onPause() {
        super.onPause()
        if (benchRunning) renderer.cancelBenchmark()
        glView.onPause()
    }

    override fun onResume() { super.onResume(); glView.onResume() }
}
