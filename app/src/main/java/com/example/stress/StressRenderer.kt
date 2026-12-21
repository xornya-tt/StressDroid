package com.example.stress

import android.opengl.GLES20.*
import android.opengl.GLES30.*
import android.opengl.GLES31
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

/** All user-tunable options. Written from the UI thread, read on the GL thread once per frame. */
class Settings {
    @Volatile var shadows = true
    @Volatile var cascades = false
    @Volatile var resScale = 1f
    @Volatile var msaa = 0
    @Volatile var heavy = 0          // 0..3 -> 0/16/64/256 loop iterations per pixel
    @Volatile var fog = true
    @Volatile var sky = true
    @Volatile var bloom = false
    @Volatile var reflections = false
    @Volatile var textures = false
    @Volatile var motion = false
    @Volatile var culling = false
    @Volatile var lod = false
    @Volatile var partMode = 0       // 0 off, 1 vertex shader, 2 compute
    @Volatile var partCount = 100_000
    @Volatile var physics = 0        // CPU bodies

    fun copyFrom(o: Settings) {
        shadows = o.shadows; cascades = o.cascades; resScale = o.resScale; msaa = o.msaa; heavy = o.heavy
        fog = o.fog; sky = o.sky; bloom = o.bloom; reflections = o.reflections; textures = o.textures
        motion = o.motion; culling = o.culling; lod = o.lod
        partMode = o.partMode; partCount = o.partCount; physics = o.physics
    }
}

class BenchStats(val avgFps: Double, val minFps: Double, val low1Fps: Double, val avgMs: Double, val frames: Int)

private const val TAG = "Stress3D"
private const val PASS_SHADOW = 0
private const val PASS_REFL = 1
private const val PASS_MAIN = 2
private const val WATER_Y = .3f
private const val FOV = 50f

internal class Prog(val id: Int) {
    private val m = HashMap<String, Int>()
    fun u(name: String): Int = m.getOrPut(name) { glGetUniformLocation(id, name) }
}

class StressRenderer(private val report: (Float?, String) -> Unit) : GLSurfaceView.Renderer {
    /** Benchmark callbacks, called on the GL thread. */
    var onBenchProgress: (Int, Float, FloatArray) -> Unit = { _, _, _ -> }
    var onBenchDone: (BenchReport?, String?) -> Unit = { _, _ -> }
    @Volatile private var benchStart = false
    @Volatile private var benchCancel = false
    @Volatile private var benchPlan = Benchmark.score
    fun startBenchmark(plan: BenchPlan) { benchPlan = plan; benchCancel = false; benchStart = true }
    fun cancelBenchmark() { benchCancel = true }

    private class Run(val plan: BenchPlan) {
        var series = Series(plan.bucketS, plan.points)
        val saved = Settings(); var map = MapType.CITY; var perType = 0; lateinit var frac: FloatArray
        var custom: MeshData? = null
        var index = 0; var testStart = 0L; var lastProgress = 0L
        var times = LongArray(4096); var n = 0
        val results = ArrayList<TestResult>()
    }
    private var run: Run? = null
    val s = Settings()
    @Volatile var deviceInfo = "GL context not ready yet"
    @Volatile var maxSamples = 4
    @Volatile var computeOk = false

    private val NT = MapGen.NTYPES
    private val SH = 2048

    // ---------------------------------------------------------------- settings API (UI thread)
    @Volatile private var perType = 2000
    @Volatile private var dirty = true
    @Volatile private var refilter = false
    @Volatile private var mapType = MapType.CITY
    private val frac = FloatArray(NT) { 1f }
    @Volatile private var pendingCustom: MeshData? = null
    @Volatile private var pendingReset = false
    private var customData: MeshData? = null
    private var cache: Array<FBuf>? = null

    val count: Int get() = perType
    fun setCount(v: Int) { val c = v.coerceIn(100, 400_000); if (c != perType) { perType = c; dirty = true } }
    val mapIndex: Int get() = mapType.ordinal
    fun setMap(i: Int) {
        val t = MapType.values()[i.coerceIn(0, MapType.values().size - 1)]
        if (t != mapType) { mapType = t; dirty = true }
    }
    fun typeFraction(i: Int) = frac[i]
    fun setTypeFraction(i: Int, f: Float) { frac[i] = f.coerceIn(0f, 1f); refilter = true }
    fun setCustomModel(m: MeshData) { pendingCustom = m }
    fun resetCustomModel() { pendingReset = true }

    // ---------------------------------------------------------------- GL objects
    private var mainP: Prog? = null; private var skyP: Prog? = null; private var postP: Prog? = null
    private var partP: Prog? = null; private var compP: Prog? = null
    private var lastLog = ""
    private lateinit var models: Array<Model>
    private lateinit var dynInst: InstBuf
    private lateinit var dynModel: Model
    private var defaultMonkey: List<GpuMesh> = emptyList()
    private var emptyVao = 0; private var partVaoVS = 0; private var partVaoBuf = 0
    private var shTex = 0; private var shFbo = 0
    private var tex = 0
    private var sceneTex = 0; private var resolveFbo = 0; private var resolveDepth = 0
    private var msaaFbo = 0; private var msaaColor = 0; private var msaaDepth = 0
    private var sceneW = 0; private var sceneH = 0; private var sceneMsaa = -1
    private var failedKey = -1L
    private val bloomTex = IntArray(2); private val bloomFbo = IntArray(2); private var bloomW = 0; private var bloomH = 0
    private var reflTex = 0; private var reflFbo = 0; private var reflDepth = 0; private var reflW = 0; private var reflH = 0
    private var ssbo = 0; private var ssboCount = 0

    // ---------------------------------------------------------------- frame state
    private var vw = 1; private var vh = 1; private var aspect = 1f
    private var t0 = System.nanoTime(); private var lastFrameT = 0L
    private var half = 30f; private var camDist = 60f
    private val proj = FloatArray(16); private val view = FloatArray(16); private val vp = FloatArray(16)
    private val invVP = FloatArray(16); private val tmpM = FloatArray(16)
    private val reflView = FloatArray(16); private val reflVP = FloatArray(16)
    private val camPos = FloatArray(3); private val fwd = FloatArray(3); private val right = FloatArray(3); private val up = FloatArray(3)
    private val lVP = FloatArray(48); private val bias = FloatArray(3); private val splits = FloatArray(3)
    private val frustum = Frustum()
    private val lightDir = floatArrayOf(.5f, .7f, .4f).also {
        val l = sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]); for (i in 0..2) it[i] /= l
    }
    private val physics = Physics(); private var physApplied = -1; private var physBuf = FloatArray(12)
    private var physMs = 0f
    private var effPartMode = 0; private var effPartCount = 0

    // per-frame copies of settings
    private var fShadows = true; private var fCascadeN = 1; private var fTex = false; private var fHeavy = 0
    private var fReflOn = false; private var fFog = 0f; private var fMotion = false
    private var fCull = false; private var fLod = false; private var fPhys = 0
    private var targetW = 1; private var targetH = 1
    private var haveWater = false

    // statistics
    private var frames = 0; private var lastT = System.nanoTime()
    private var genMs = 0L
    private var statInst = 0L; private var statTris = 0L; private var totalInst = 0L
    private var lastInst = 0L; private var lastTris = 0L
    private val ft = LongArray(1024); private var ftI = 0; private var ftN = 0

    // ---------------------------------------------------------------- results
    fun stats(): BenchStats {
        val a = synchronized(ft) { ft.copyOf(ftN) }
        if (a.size < 5) return BenchStats(0.0, 0.0, 0.0, 0.0, a.size)
        val sum = a.sum().toDouble()
        val avgMs = sum / a.size / 1e6
        a.sort()
        val worst = a.last() / 1e6
        val k = max(1, a.size / 100)
        var tail = 0.0
        for (i in 0 until k) tail += a[a.size - 1 - i]
        return BenchStats(1000.0 / avgMs, 1000.0 / worst, 1000.0 / (tail / k / 1e6), avgMs, a.size)
    }

    fun csvHeader() = "time,device,gpu,map,count_per_type,instances_total,instances_drawn,triangles_drawn,res_scale,msaa," +
        "shadows,cascades,fog,sky,bloom,reflections,textures,heavy,motion,culling,lod,particles_mode,particles,physics_bodies," +
        "avg_fps,min_fps,low1_fps,avg_frame_ms"

    fun csvLine(time: String, device: String): String {
        val st = stats()
        val gpu = deviceInfo.lineSequence().firstOrNull()?.removePrefix("GPU: ") ?: ""
        fun b(v: Boolean) = if (v) 1 else 0
        return listOf(time, device, gpu, mapType.title, perType, totalInst, lastInst, lastTris,
            s.resScale, s.msaa, b(s.shadows), b(s.cascades), b(s.fog), b(s.sky), b(s.bloom), b(s.reflections),
            b(s.textures), s.heavy, b(s.motion), b(s.culling), b(s.lod), s.partMode, s.partCount, s.physics,
            "%.1f".format(java.util.Locale.US, st.avgFps), "%.1f".format(java.util.Locale.US, st.minFps),
            "%.1f".format(java.util.Locale.US, st.low1Fps), "%.2f".format(java.util.Locale.US, st.avgMs))
            .joinToString(",") { it.toString().replace(',', ';') }
    }

    // ---------------------------------------------------------------- shader helpers
    private fun compile(type: Int, src: String): Int {
        val sh = glCreateShader(type); glShaderSource(sh, src); glCompileShader(sh)
        val ok = IntArray(1); glGetShaderiv(sh, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) { lastLog = glGetShaderInfoLog(sh); Log.e(TAG, "Shader compile error: $lastLog"); glDeleteShader(sh); return 0 }
        return sh
    }

    private fun link(vararg shaders: Int): Prog? {
        if (shaders.any { it == 0 }) return null
        val p = glCreateProgram()
        for (sh in shaders) glAttachShader(p, sh)
        glLinkProgram(p)
        val ok = IntArray(1); glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
        for (sh in shaders) glDeleteShader(sh)
        if (ok[0] == 0) { lastLog = glGetProgramInfoLog(p); Log.e(TAG, "Program link error: $lastLog"); glDeleteProgram(p); return null }
        return Prog(p)
    }

    private fun makeProgram(vsSrc: String, fsSrc: String) =
        link(compile(GL_VERTEX_SHADER, vsSrc), compile(GL_FRAGMENT_SHADER, fsSrc))

    // ---------------------------------------------------------------- GL resources
    private fun newTex2D(w: Int, h: Int): Int {
        val t = IntArray(1); glGenTextures(1, t, 0); glBindTexture(GL_TEXTURE_2D, t[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return t[0]
    }

    private fun newRb(fmt: Int, w: Int, h: Int, samples: Int): Int {
        val r = IntArray(1); glGenRenderbuffers(1, r, 0); glBindRenderbuffer(GL_RENDERBUFFER, r[0])
        if (samples > 0) glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, fmt, w, h)
        else glRenderbufferStorage(GL_RENDERBUFFER, fmt, w, h)
        return r[0]
    }

    private fun newFbo(): Int { val f = IntArray(1); glGenFramebuffers(1, f, 0); glBindFramebuffer(GL_FRAMEBUFFER, f[0]); return f[0] }
    private fun fboOk() = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
    private fun delTex(t: Int) { if (t != 0) glDeleteTextures(1, intArrayOf(t), 0) }
    private fun delRb(r: Int) { if (r != 0) glDeleteRenderbuffers(1, intArrayOf(r), 0) }
    private fun delFbo(f: Int) { if (f != 0) glDeleteFramebuffers(1, intArrayOf(f), 0) }

    private fun destroyScene() {
        delFbo(resolveFbo); delFbo(msaaFbo); delTex(sceneTex); delRb(resolveDepth); delRb(msaaColor); delRb(msaaDepth)
        resolveFbo = 0; msaaFbo = 0; sceneTex = 0; resolveDepth = 0; msaaColor = 0; msaaDepth = 0
        sceneW = 0; sceneH = 0; sceneMsaa = -1
    }

    private fun createScene(w: Int, h: Int, msaa: Int): Boolean {
        destroyScene()
        sceneTex = newTex2D(w, h)
        resolveFbo = newFbo()
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, sceneTex, 0)
        if (msaa == 0) {
            resolveDepth = newRb(GL_DEPTH_COMPONENT24, w, h, 0)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, resolveDepth)
        }
        var ok = fboOk()
        if (msaa > 0) {
            msaaFbo = newFbo()
            msaaColor = newRb(GL_RGBA8, w, h, msaa)
            msaaDepth = newRb(GL_DEPTH_COMPONENT24, w, h, msaa)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msaaColor)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, msaaDepth)
            ok = ok && fboOk()
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        if (!ok) { destroyScene(); return false }
        sceneW = w; sceneH = h; sceneMsaa = msaa
        return true
    }

    private fun createBloom(w: Int, h: Int) {
        for (i in 0..1) { delTex(bloomTex[i]); delFbo(bloomFbo[i]) }
        bloomW = w; bloomH = h
        for (i in 0..1) {
            bloomTex[i] = newTex2D(w, h)
            bloomFbo[i] = newFbo()
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, bloomTex[i], 0)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun createRefl(w: Int, h: Int) {
        delTex(reflTex); delFbo(reflFbo); delRb(reflDepth)
        reflW = w; reflH = h
        reflTex = newTex2D(w, h)
        reflFbo = newFbo()
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, reflTex, 0)
        reflDepth = newRb(GL_DEPTH_COMPONENT24, w, h, 0)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, reflDepth)
        if (!fboOk()) { delTex(reflTex); delFbo(reflFbo); delRb(reflDepth); reflTex = 0; reflFbo = 0; reflDepth = 0; reflW = 0; reflH = 0 }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun makeTexture(): Int {
        val n = 256
        val px = ByteBuffer.allocateDirect(n * n * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until n) for (x in 0 until n) {
            val row = y / 32
            val bx = (x + (row % 2) * 32) % 64
            val mortar = bx < 3 || (y % 32) < 3
            val hsh = ((x * 73856093) xor (y * 19349663)) and 0xFF
            val noise = hsh / 255f
            var v = if (mortar) .35f + noise * .1f else .70f + noise * .15f
            v += sin(x * .21f) * sin(y * .17f) * .04f
            val b = (v.coerceIn(0f, 1f) * 255).toInt()
            px.put(b.toByte()); px.put((b * .95f).toInt().toByte()); px.put((b * .9f).toInt().toByte()); px.put(255.toByte())
        }
        px.position(0)
        val t = IntArray(1); glGenTextures(1, t, 0); glBindTexture(GL_TEXTURE_2D, t[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, n, n, 0, GL_RGBA, GL_UNSIGNED_BYTE, px)
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        return t[0]
    }

    private fun resetHandles() {
        mainP = null; skyP = null; postP = null; partP = null; compP = null
        sceneTex = 0; resolveFbo = 0; resolveDepth = 0; msaaFbo = 0; msaaColor = 0; msaaDepth = 0
        sceneW = 0; sceneH = 0; sceneMsaa = -1; failedKey = -1L
        bloomTex.fill(0); bloomFbo.fill(0); bloomW = 0; bloomH = 0
        reflTex = 0; reflFbo = 0; reflDepth = 0; reflW = 0; reflH = 0
        ssbo = 0; ssboCount = 0
        physApplied = -1
    }

    // ---------------------------------------------------------------- GLSurfaceView.Renderer
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        resetHandles()
        glEnable(GL_DEPTH_TEST)
        mainP = makeProgram(Shaders.VS, Shaders.FS)
        val mainLog = lastLog
        skyP = makeProgram(Shaders.SKY_VS, Shaders.SKY_FS)
        postP = makeProgram(Shaders.POST_VS, Shaders.POST_FS)
        partP = makeProgram(Shaders.PART_VS, Shaders.PART_FS)
        if (mainP == null) report(null, "SHADER ERROR: $mainLog")

        val maj = IntArray(1); val min = IntArray(1)
        glGetIntegerv(GL_MAJOR_VERSION, maj, 0); glGetIntegerv(GL_MINOR_VERSION, min, 0)
        computeOk = maj[0] > 3 || (maj[0] == 3 && min[0] >= 1)
        if (computeOk) {
            compP = link(compile(GLES31.GL_COMPUTE_SHADER, Shaders.COMP))
            if (compP == null) computeOk = false
        }
        val ms = IntArray(1); glGetIntegerv(GL_MAX_SAMPLES, ms, 0); maxSamples = max(ms[0], 0)
        val mt = IntArray(1); glGetIntegerv(GL_MAX_TEXTURE_SIZE, mt, 0)
        val vu = IntArray(1); glGetIntegerv(GL_MAX_VERTEX_UNIFORM_VECTORS, vu, 0)
        val fu = IntArray(1); glGetIntegerv(GL_MAX_FRAGMENT_UNIFORM_VECTORS, fu, 0)
        val ext = (glGetString(GL_EXTENSIONS) ?: "").split(' ').count { it.isNotEmpty() }
        deviceInfo = "GPU: ${glGetString(GL_RENDERER)}\nVendor: ${glGetString(GL_VENDOR)}\n" +
            "OpenGL ES: ${glGetString(GL_VERSION)}\nGLSL: ${glGetString(GL_SHADING_LANGUAGE_VERSION)}\n" +
            "Context: ${maj[0]}.${min[0]}\nMax texture size: ${mt[0]}\nMax MSAA samples: ${ms[0]}\n" +
            "Max vertex/fragment uniform vectors: ${vu[0]} / ${fu[0]}\n" +
            "Compute shaders: ${if (computeOk) "yes" else "no (needs ES 3.1)"}\nExtensions: $ext"

        val v = IntArray(1)
        glGenVertexArrays(1, v, 0); emptyVao = v[0]
        glGenVertexArrays(1, v, 0); partVaoVS = v[0]
        glGenVertexArrays(1, v, 0); partVaoBuf = v[0]

        val ibs = Array(NT) { InstBuf() }
        models = Array(NT) { i -> Model(ibs[i], Meshes.lods(i).map { GpuMesh(it, ibs[i]) }) }
        defaultMonkey = models[4].lods
        customData?.let { models[4].lods = listOf(GpuMesh(it, models[4].ib)) }
        dynInst = InstBuf()
        dynModel = Model(dynInst, listOf(GpuMesh(Meshes.sphere(10, 14), dynInst)))

        // cascaded shadow map: 3 depth layers
        val t = IntArray(1); glGenTextures(1, t, 0); shTex = t[0]
        glBindTexture(GL_TEXTURE_2D_ARRAY, shTex)
        glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_DEPTH_COMPONENT24, SH, SH, 3, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, null)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL)
        val f = IntArray(1); glGenFramebuffers(1, f, 0); shFbo = f[0]
        glBindFramebuffer(GL_FRAMEBUFFER, shFbo)
        glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, shTex, 0, 0)
        glDrawBuffers(1, intArrayOf(GL_NONE), 0); glReadBuffer(GL_NONE)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)

        tex = makeTexture()
        dirty = true
        t0 = System.nanoTime(); lastFrameT = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        vw = max(w, 1); vh = max(h, 1); aspect = vw.toFloat() / vh
    }

    // ---------------------------------------------------------------- map data
    private fun rebuild() {
        dirty = false  // reset first: a button press during the rebuild must trigger another one
        val tStart = System.nanoTime()
        var ext = 10f
        try {
            cache = null
            val data = MapGen.generate(mapType, perType * 6)
            data.forEach { fb ->
                var k = 0
                while (k < fb.n) { ext = max(ext, max(abs(fb.a[k]), abs(fb.a[k + 2]))); k += 12 }
            }
            half = ext
            camDist = half * 1.8f
            cache = data
            uploadAll()
        } catch (e: OutOfMemoryError) {
            cache = null
            perType = (perType / 2).coerceAtLeast(100)
            dirty = true
            report(null, "Out of memory, reducing count to $perType")
            return
        }
        genMs = (System.nanoTime() - tStart) / 1_000_000
    }

    private fun uploadAll() {
        cache?.forEachIndexed { i, fb -> models[i].ib.upload(fb, frac[i], half) }
        totalInst = models.sumOf { it.ib.count.toLong() }
        haveWater = models[6].ib.count > 0
    }

    private fun reupload() {
        refilter = false
        try { uploadAll() } catch (e: OutOfMemoryError) { report(null, "Out of memory while filtering") }
    }

    private fun applyPending() {
        if (pendingReset) {
            pendingReset = false; customData = null; models[4].lods = defaultMonkey
        }
        val pm = pendingCustom
        if (pm != null) {
            pendingCustom = null; customData = pm
            models[4].lods = listOf(GpuMesh(pm, models[4].ib))
        }
    }

    // ---------------------------------------------------------------- targets
    /** @return true when the scene is rendered straight to the screen */
    private fun ensureTargets(): Boolean {
        val scale = s.resScale
        var msaa = s.msaa
        if (msaa > 0) { msaa = min(msaa, maxSamples); if (msaa < 2) msaa = 0 }
        val bloom = s.bloom && postP != null
        val bench = run != null
        val needOff = bench || scale != 1f || msaa > 0 || bloom
        val base = if (bench) Benchmark.renderSize(vw, vh) else vw to vh
        val w = max((base.first * scale).toInt(), 64); val h = max((base.second * scale).toInt(), 64)
        var direct = true
        if (needOff) {
            val key = (w.toLong() shl 40) or (h.toLong() shl 16) or msaa.toLong()
            if (sceneW != w || sceneH != h || sceneMsaa != msaa) {
                if (key != failedKey) {
                    if (!createScene(w, h, msaa)) { failedKey = key; report(null, "Offscreen target failed (${w}x$h, MSAA $msaa), rendering directly") }
                }
            }
            direct = !(sceneW == w && sceneH == h && sceneMsaa == msaa && sceneTex != 0)
        }
        if (direct) { targetW = vw; targetH = vh } else { targetW = sceneW; targetH = sceneH }
        if (!direct && bloom) {
            val bw = max(sceneW / 4, 16); val bh = max(sceneH / 4, 16)
            if (bw != bloomW || bh != bloomH || bloomTex[0] == 0) createBloom(bw, bh)
        }
        if (s.reflections && haveWater) {
            val rw = max(targetW / 2, 16); val rh = max(targetH / 2, 16)
            if (rw != reflW || rh != reflH || reflTex == 0) createRefl(rw, rh)
        }
        return direct
    }

    // ---------------------------------------------------------------- drawing
    private fun moveFor(i: Int): Int {
        if (!fMotion) return 0
        return when (i) { 2, 4, 5 -> 1; 7 -> if (mapType == MapType.SPACE) 1 else 0; else -> 0 }
    }

    private fun drawModel(m: Model, isMain: Boolean) {
        val ib = m.ib
        val n = ib.count
        if (n == 0) return
        val lods = m.lods
        val chunked = m !== dynModel            // physics bodies are dynamic: no chunks
        val useLod = chunked && fLod && lods.size > 1
        if (!(chunked && (fCull || useLod))) {
            lods[0].draw(0, n)
            if (isMain) { statInst += n; statTris += lods[0].triangles.toLong() * n }
            return
        }
        var runStart = -1; var runEnd = 0; var runLod = 0
        for (c in 0 until CG * CG) {
            val st = ib.cStart[c]
            val cnt = ib.cStart[c + 1] - st
            if (cnt == 0) continue
            if (fCull && !frustum.visible(ib.minX[c], ib.maxX[c], ib.minY[c], ib.maxY[c], ib.minZ[c], ib.maxZ[c])) continue
            var lod = 0
            if (useLod) {
                val dx = (ib.minX[c] + ib.maxX[c]) * .5f - camPos[0]
                val dy = (ib.minY[c] + ib.maxY[c]) * .5f - camPos[1]
                val dz = (ib.minZ[c] + ib.maxZ[c]) * .5f - camPos[2]
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                lod = if (d < camDist) 0 else if (d < camDist * 1.5f) 1 else 2
                lod = min(lod, lods.size - 1)
            }
            if (runStart >= 0 && st == runEnd && lod == runLod) {
                runEnd += cnt
            } else {
                flushRun(m, runLod, runStart, runEnd, isMain)
                runStart = st; runEnd = st + cnt; runLod = lod
            }
        }
        flushRun(m, runLod, runStart, runEnd, isMain)
    }

    private fun flushRun(m: Model, lod: Int, start: Int, end: Int, isMain: Boolean) {
        if (start < 0 || end <= start) return
        val mesh = m.lods[lod]
        mesh.draw(start, end - start)
        if (isMain) { statInst += (end - start); statTris += mesh.triangles.toLong() * (end - start) }
    }

    private fun drawWorld(m: FloatArray, pass: Int, cam: FloatArray, t: Float) {
        val P = mainP ?: return
        glUseProgram(P.id)
        frustum.set(m)
        glUniformMatrix4fv(P.u("uVP"), 1, false, m, 0)
        glUniform1f(P.u("uTime"), t)
        glUniform1i(P.u("uShadow"), 0); glUniform1i(P.u("uTex"), 1); glUniform1i(P.u("uRefl"), 2)
        val shadowPass = pass == PASS_SHADOW
        glUniform1i(P.u("uShadowOn"), if (!shadowPass && fShadows) 1 else 0)
        glUniform1i(P.u("uHeavy"), if (shadowPass) 0 else fHeavy)
        glUniform1i(P.u("uUseTex"), if (!shadowPass && fTex) 1 else 0)
        glUniform1f(P.u("uFog"), if (shadowPass) 0f else fFog)
        glUniform1i(P.u("uClip"), if (pass == PASS_REFL) 1 else 0)
        glUniform1f(P.u("uClipH"), WATER_Y)
        glUniform1i(P.u("uReflOn"), if (pass == PASS_MAIN && fReflOn) 1 else 0)
        if (!shadowPass) {
            glUniformMatrix4fv(P.u("uLightVP"), 3, false, lVP, 0)
            glUniform3f(P.u("uSplits"), splits[0], splits[1], splits[2])
            glUniform3f(P.u("uBias"), bias[0], bias[1], bias[2])
            glUniform1i(P.u("uCascades"), fCascadeN)
            glUniform1f(P.u("uTexel"), 1f / SH)
            glUniform3f(P.u("uLightDir"), lightDir[0], lightDir[1], lightDir[2])
            glUniform3f(P.u("uCam"), cam[0], cam[1], cam[2])
            val hc = mapType.hor
            glUniform3f(P.u("uFogCol"), hc[0], hc[1], hc[2])
            glUniform2f(P.u("uScreen"), targetW.toFloat(), targetH.toFloat())
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D_ARRAY, shTex)
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, tex)
            glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, if (pass == PASS_MAIN && fReflOn) reflTex else 0)
            glActiveTexture(GL_TEXTURE0)
        }
        val isMain = pass == PASS_MAIN
        glUniform1i(P.u("uWater"), 0)
        for (i in 0 until NT) {
            if (i == 6) continue
            glUniform1i(P.u("uFlat"), if (i < 2) 1 else 0)
            glUniform1i(P.u("uMove"), moveFor(i))
            drawModel(models[i], isMain)
        }
        if (fPhys > 0) {
            glUniform1i(P.u("uFlat"), 0); glUniform1i(P.u("uMove"), 0)
            drawModel(dynModel, isMain)
        }
        if (isMain) {
            glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            glDepthMask(false)
            glUniform1i(P.u("uWater"), 1); glUniform1i(P.u("uFlat"), 1); glUniform1i(P.u("uMove"), 0)
            drawModel(models[6], true)
            glUniform1i(P.u("uWater"), 0)
            glDepthMask(true); glDisable(GL_BLEND)
            drawParticles(m, t)
        }
    }

    private fun drawSky(vpMat: FloatArray, cam: FloatArray) {
        val P = skyP ?: return
        if (!Mat4.invert(invVP, vpMat)) return
        glDisable(GL_DEPTH_TEST); glDepthMask(false)
        glUseProgram(P.id)
        glUniformMatrix4fv(P.u("uInvVP"), 1, false, invVP, 0)
        glUniform3f(P.u("uCam"), cam[0], cam[1], cam[2])
        glUniform3f(P.u("uTop"), mapType.top[0], mapType.top[1], mapType.top[2])
        glUniform3f(P.u("uHor"), mapType.hor[0], mapType.hor[1], mapType.hor[2])
        glUniform3f(P.u("uLightDir"), lightDir[0], lightDir[1], lightDir[2])
        glUniform1i(P.u("uStars"), if (mapType.stars) 1 else 0)
        glBindVertexArray(emptyVao)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        glEnable(GL_DEPTH_TEST); glDepthMask(true)
    }

    private fun clearTarget(vpMat: FloatArray, cam: FloatArray) {
        if (s.sky && skyP != null) {
            glClear(GL_DEPTH_BUFFER_BIT)
            drawSky(vpMat, cam)
        } else {
            val h = mapType.hor
            glClearColor(h[0], h[1], h[2], 1f)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        }
    }

    // ---------------------------------------------------------------- particles
    private fun ensureSsbo(n: Int, spread: Float, top: Float) {
        if (ssbo != 0 && ssboCount == n) return
        if (ssbo != 0) { glDeleteBuffers(1, intArrayOf(ssbo), 0); ssbo = 0 }
        val b = IntArray(1); glGenBuffers(1, b, 0); ssbo = b[0]; ssboCount = n
        val data = ByteBuffer.allocateDirect(n * 32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val rnd = java.util.Random(11)
        for (i in 0 until n) {
            data.put((rnd.nextFloat() - .5f) * 2f * spread); data.put(rnd.nextFloat() * top * .5f)
            data.put((rnd.nextFloat() - .5f) * 2f * spread); data.put(.05f + rnd.nextFloat() * .95f)
            data.put((rnd.nextFloat() - .5f) * 4f); data.put(rnd.nextFloat() * top * .3f)
            data.put((rnd.nextFloat() - .5f) * 4f); data.put(0f)
        }
        data.position(0)
        glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, ssbo)
        glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, n * 32, data, GL_DYNAMIC_COPY)
        glBindVertexArray(partVaoBuf)
        glBindBuffer(GL_ARRAY_BUFFER, ssbo)
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 4, GL_FLOAT, false, 32, 0); glVertexAttribDivisor(0, 1)
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 4, GL_FLOAT, false, 32, 16); glVertexAttribDivisor(1, 1)
        glBindVertexArray(0)
    }

    private fun partSpread() = half * .8f
    private fun partTop() = max(15f, half * .5f)

    private fun updateParticles(dt: Float, t: Float) {
        var mode = s.partMode
        if (mode == 2 && (!computeOk || compP == null)) mode = 1
        if (mode == 1 && partP == null) mode = 0
        effPartMode = mode
        val n = s.partCount.coerceIn(1000, 1_000_000)
        effPartCount = if (mode == 0) 0 else n
        if (mode != 2) return
        val C = compP ?: return
        try {
            ensureSsbo(n, partSpread(), partTop())
        } catch (e: OutOfMemoryError) { effPartMode = 0; return }
        glUseProgram(C.id)
        glUniform1f(C.u("uDt"), dt); glUniform1f(C.u("uTime"), t)
        glUniform1f(C.u("uSpread"), partSpread()); glUniform1f(C.u("uTop"), partTop())
        glUniform1i(C.u("uCount"), n)
        glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 0, ssbo)
        GLES31.glDispatchCompute((n + 127) / 128, 1, 1)
        GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT or GLES31.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT)
    }

    private fun drawParticles(m: FloatArray, t: Float) {
        val mode = effPartMode
        val P = partP ?: return
        if (mode == 0 || effPartCount == 0) return
        glUseProgram(P.id)
        glUniformMatrix4fv(P.u("uVP"), 1, false, m, 0)
        glUniform3f(P.u("uRight"), right[0], right[1], right[2])
        glUniform3f(P.u("uUp"), up[0], up[1], up[2])
        glUniform1f(P.u("uTime"), t)
        glUniform1i(P.u("uMode"), if (mode == 2) 1 else 0)
        glUniform1f(P.u("uSize"), max(.15f, half * .004f))
        glUniform1f(P.u("uSpread"), partSpread()); glUniform1f(P.u("uTop"), partTop())
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE)
        glDepthMask(false)
        glBindVertexArray(if (mode == 2) partVaoBuf else partVaoVS)
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, effPartCount)
        glDepthMask(true); glDisable(GL_BLEND)
        statTris += 2L * effPartCount
    }

    // ---------------------------------------------------------------- passes
    private fun renderShadows(t: Float) {
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D_ARRAY, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, shFbo)
        glViewport(0, 0, SH, SH)
        glColorMask(false, false, false, false)
        glEnable(GL_POLYGON_OFFSET_FILL); glPolygonOffset(2f, 4f)
        for (ci in 0 until fCascadeN) {
            glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, shTex, 0, ci)
            glClear(GL_DEPTH_BUFFER_BIT)
            System.arraycopy(lVP, ci * 16, tmpM, 0, 16)
            drawWorld(tmpM, PASS_SHADOW, camPos, t)
        }
        glDisable(GL_POLYGON_OFFSET_FILL)
        glColorMask(true, true, true, true)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun renderReflection(t: Float) {
        // mirror the camera in the plane y = WATER_Y: the water fragment keeps its screen position
        val r = FloatArray(16); Mat4.identity(r); r[5] = -1f; r[13] = 2f * WATER_Y
        Mat4.mul(reflView, view, r)
        Mat4.mul(reflVP, proj, reflView)
        val mc = floatArrayOf(camPos[0], 2f * WATER_Y - camPos[1], camPos[2])
        glBindFramebuffer(GL_FRAMEBUFFER, reflFbo)
        glViewport(0, 0, reflW, reflH)
        clearTarget(reflVP, mc)
        drawWorld(reflVP, PASS_REFL, mc, t)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun postProcess(direct: Boolean, bloom: Boolean) {
        if (direct) return
        if (sceneMsaa > 0) {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo)
            glBlitFramebuffer(0, 0, sceneW, sceneH, 0, 0, sceneW, sceneH, GL_COLOR_BUFFER_BIT, GL_NEAREST)
        }
        val P = postP
        if (bloom && P != null && bloomTex[0] != 0) {
            glDisable(GL_DEPTH_TEST)
            glUseProgram(P.id)
            glUniform1i(P.u("uTex0"), 0); glUniform1i(P.u("uTex1"), 1)
            glBindVertexArray(emptyVao)
            // bright pass (downsample)
            glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[0]); glViewport(0, 0, bloomW, bloomH)
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, sceneTex)
            glUniform1i(P.u("uMode"), 0); glUniform1f(P.u("uThresh"), .7f)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            // two separable blur iterations
            glUniform1i(P.u("uMode"), 1)
            for (it in 0..1) {
                glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[1]); glBindTexture(GL_TEXTURE_2D, bloomTex[0])
                glUniform2f(P.u("uDir"), 1f / bloomW, 0f); glDrawArrays(GL_TRIANGLES, 0, 3)
                glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[0]); glBindTexture(GL_TEXTURE_2D, bloomTex[1])
                glUniform2f(P.u("uDir"), 0f, 1f / bloomH); glDrawArrays(GL_TRIANGLES, 0, 3)
            }
            // composite to the screen
            glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, vw, vh)
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, sceneTex)
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, bloomTex[0])
            glUniform1i(P.u("uMode"), 2); glUniform1f(P.u("uBloomK"), .9f)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            glActiveTexture(GL_TEXTURE0)
            glEnable(GL_DEPTH_TEST)
        } else {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, resolveFbo)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
            glBlitFramebuffer(0, 0, sceneW, sceneH, 0, 0, vw, vh, GL_COLOR_BUFFER_BIT, GL_LINEAR)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    // ---------------------------------------------------------------- frame
    override fun onDrawFrame(gl: GL10?) {
        if (mainP == null) {
            glClearColor(.35f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
            val n = System.nanoTime()
            if (n - lastT > 1_000_000_000L) {
                lastT = n; report(null, "SHADER ERROR, see logcat: $lastLog")
                if (benchStart) { benchStart = false; onBenchDone(null, "Шейдер не собрался") }
            }
            return
        }
        if (benchStart) { benchStart = false; if (run == null) beginBenchmark() }
        if (run != null) { benchFrame(); return }

        val now = System.nanoTime()
        val dtNs = if (lastFrameT == 0L) 16_000_000L else now - lastFrameT
        lastFrameT = now
        synchronized(ft) { ft[ftI] = dtNs; ftI = (ftI + 1) % ft.size; if (ftN < ft.size) ftN++ }

        applyPending()
        if (dirty) rebuild() else if (refilter) reupload()
        val direct = renderScene(((now - t0) / 1e9).toFloat(), (dtNs / 1e9f).coerceIn(0f, .1f))

        frames++
        if (now - lastT > 1_000_000_000L) {
            val fps = frames * 1e9 / (now - lastT)
            val res = if (direct) "" else "  ·  ${sceneW}x$sceneH" + (if (sceneMsaa > 0) " MSAA$sceneMsaa" else "")
            val extra = (if (effPartMode > 0) "\nЧастицы ${effPartCount / 1000}k" + (if (effPartMode == 2) " (GPU)" else "") else "") +
                (if (fPhys > 0) "\nФизика $fPhys тел, %.1f мс".format(physMs) else "")
            report(fps.toFloat(), "Объекты $lastInst / $totalInst$res\nТреугольники %.2f млн  ·  генерация $genMs мс$extra"
                .format(lastTris / 1e6))
            frames = 0; lastT = now
        }
    }

    /** Draws one complete frame. @return true when it went straight to the screen */
    private fun renderScene(t: Float, dt: Float): Boolean {
        // settings snapshot for this frame
        fShadows = s.shadows
        fCascadeN = if (s.cascades) 3 else 1
        fTex = s.textures; fHeavy = intArrayOf(0, 16, 64, 256)[s.heavy.coerceIn(0, 3)]
        fFog = if (s.fog) mapType.fogK / half else 0f
        fMotion = s.motion; fCull = s.culling; fLod = s.lod; fPhys = s.physics

        val direct = ensureTargets()
        fReflOn = s.reflections && haveWater && reflTex != 0
        val bloom = s.bloom && !direct && postP != null

        // camera
        val ang = t * .12f
        camPos[0] = sin(ang) * camDist; camPos[1] = camDist * .7f; camPos[2] = cos(ang) * camDist
        val fl = sqrt(camPos[0] * camPos[0] + camPos[1] * camPos[1] + camPos[2] * camPos[2])
        for (i in 0..2) fwd[i] = -camPos[i] / fl
        val rx = fwd[1] * 0f - fwd[2] * 1f; val ry = fwd[2] * 0f - fwd[0] * 0f; val rz = fwd[0] * 1f - fwd[1] * 0f
        val rl = sqrt(rx * rx + ry * ry + rz * rz)
        right[0] = rx / rl; right[1] = ry / rl; right[2] = rz / rl
        up[0] = right[1] * fwd[2] - right[2] * fwd[1]
        up[1] = right[2] * fwd[0] - right[0] * fwd[2]
        up[2] = right[0] * fwd[1] - right[1] * fwd[0]
        val near = max(camDist * .1f, .5f); val far = camDist * 6f
        val tAspect = targetW.toFloat() / targetH
        Mat4.perspective(proj, FOV, tAspect, near, far)
        Mat4.lookAt(view, camPos[0], camPos[1], camPos[2], 0f, 0f, 0f, 0f, 1f, 0f)
        Mat4.mul(vp, proj, view)

        // CPU physics and particles
        updatePhysics(dt)
        updateParticles(dt, t)

        // shadow cascades
        if (fShadows) {
            val margin = 80f + half * .1f
            if (fCascadeN > 1) {
                Cascades.fit(lVP, bias, splits, 3, camPos, fwd, right, up, FOV, tAspect, near,
                    min(far, camDist * 2.3f), lightDir, margin, SH)
            } else {
                bias[0] = Cascades.lightMatrix(lVP, 0, lightDir[0], lightDir[1], lightDir[2],
                    0f, 10f, 0f, half * 1.45f + 30f, margin, SH)
            }
            renderShadows(t)
        }

        statInst = 0; statTris = 0
        if (fReflOn) renderReflection(t)

        // main pass
        if (direct) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, vw, vh)
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, if (sceneMsaa > 0) msaaFbo else resolveFbo)
            glViewport(0, 0, sceneW, sceneH)
        }
        clearTarget(vp, camPos)
        drawWorld(vp, PASS_MAIN, camPos, t)
        postProcess(direct, bloom)
        lastInst = statInst; lastTris = statTris
        return direct
    }

    // ---------------------------------------------------------------- benchmark
    private fun beginBenchmark() {
        applyPending()
        val r = Run(benchPlan)
        r.saved.copyFrom(s); r.map = mapType; r.perType = perType; r.frac = frac.copyOf()
        r.custom = customData
        customData = null; models[4].lods = defaultMonkey
        frac.fill(1f)
        run = r
        startTest(r)
    }

    private fun startTest(r: Run) {
        val test = r.plan.tests[r.index]
        s.copyFrom(Settings()); test.setup(s)
        mapType = test.map; perType = test.perType
        physApplied = -1
        onBenchProgress(r.index, 0f, FloatArray(0))
        r.series = Series(r.plan.bucketS, r.plan.points)
        rebuild()
        r.n = 0; r.testStart = System.nanoTime()
    }

    private fun endBenchmark(r: Run, report: BenchReport?, error: String?) {
        run = null
        s.copyFrom(r.saved); mapType = r.map; perType = r.perType; r.frac.copyInto(frac)
        customData = r.custom
        r.custom?.let { models[4].lods = listOf(GpuMesh(it, models[4].ib)) }
        physApplied = -1; dirty = true; lastFrameT = 0L; frames = 0; lastT = System.nanoTime()
        synchronized(ft) { ftI = 0; ftN = 0 }
        onBenchDone(report, error)
    }

    /**
     * Renders as many frames as fit in ~30 ms and times each one up to glFinish,
     * so the display refresh rate does not cap the result.
     */
    private fun benchFrame() {
        val r = run ?: return
        if (benchCancel) { cancelRun(r); return }
        if (dirty) { endBenchmark(r, null, "Не хватило памяти для сцены теста"); return }
        val length = Benchmark.WARMUP_S + r.plan.measureS
        val begin = System.nanoTime()
        do {
            val a = System.nanoTime()
            val elapsed = (a - r.testStart) / 1e9
            if (renderScene(elapsed.toFloat(), 1f / 60f)) {
                endBenchmark(r, null, "Не удалось создать буфер рендера"); return
            }
            glFinish()
            if (elapsed >= Benchmark.WARMUP_S) {
                val dur = System.nanoTime() - a
                if (r.n == r.times.size) r.times = r.times.copyOf(r.n * 2)
                r.times[r.n++] = dur
                r.series.add(elapsed - Benchmark.WARMUP_S, dur)
            }
        } while (System.nanoTime() - begin < 30_000_000L && elapsed < length)

        val now = System.nanoTime()
        val done = (now - r.testStart) / 1e9 / length
        if (done < 1.0 || r.n == 0) {
            if (now - r.lastProgress > 200_000_000L) {
                r.lastProgress = now
                onBenchProgress(r.index, done.toFloat().coerceAtMost(1f), if (r.plan.throttle) r.series.fps() else FloatArray(0))
            }
            return
        }
        addResult(r)
        r.index++
        if (r.index < r.plan.tests.size) startTest(r)
        else endBenchmark(r, BenchReport(r.results, sceneW, sceneH, r.plan.throttle, false), null)
    }

    private fun addResult(r: Run) {
        r.results.add(Benchmark.summarize(r.plan.tests[r.index].title, r.times.copyOf(r.n), r.series.fps()))
    }

    /** A stopped throttling run still has a useful graph; a stopped score run has no score. */
    private fun cancelRun(r: Run) {
        if (r.plan.throttle && r.series.fps().size >= 2) {
            addResult(r)
            endBenchmark(r, BenchReport(r.results, sceneW, sceneH, true, true), null)
        } else endBenchmark(r, null, null)
    }

    private fun updatePhysics(dt: Float) {
        val n = s.physics
        if (n != physApplied) {
            physApplied = n
            physics.reset(n)
            physBuf = FloatArray(max(n * 12, 12))
            if (n == 0) dynInst.count = 0
        }
        if (n > 0) {
            val a = System.nanoTime()
            physics.step(dt)
            physics.write(physBuf)
            val ms = (System.nanoTime() - a) / 1e6f
            physMs = physMs * .9f + ms * .1f
            dynInst.updateDynamic(physBuf, n)
        }
    }
}
