package com.example.stress

/** One fixed benchmark scene. [setup] starts from [Settings] defaults. */
class BenchTest(val title: String, val map: MapType, val perType: Int, val setup: Settings.() -> Unit)

/** A scene list with its timing. [bucketS] is the width of one point on the FPS graph. */
class BenchPlan(val tests: List<BenchTest>, val measureS: Double, val bucketS: Double, val throttle: Boolean) {
    val totalS get() = tests.size * (Benchmark.WARMUP_S + measureS)
    val points get() = Math.round(measureS / bucketS).toInt()
}

/** Collects frame times into equal time buckets. */
class Series(private val bucketS: Double, size: Int) {
    private val frames = IntArray(size)
    private val ns = LongArray(size)

    fun add(sinceStartS: Double, frameNs: Long) {
        val i = (sinceStartS / bucketS).toInt().coerceIn(0, frames.size - 1)
        frames[i]++; ns[i] += frameNs
    }

    /** FPS per bucket, up to the last bucket that has data. */
    fun fps(): FloatArray {
        val last = frames.indexOfLast { it > 0 }
        val out = ArrayList<Float>()
        for (i in 0..last) if (frames[i] > 0) out.add((frames[i] * 1e9 / ns[i]).toFloat())
        return out.toFloatArray()
    }
}

class TestResult(val title: String, val fps: Double, val low1: Double, val series: FloatArray) {
    val score: Int get() = Math.round(fps * Benchmark.POINTS_PER_FPS).toInt()
}

class BenchReport(val tests: List<TestResult>, val width: Int, val height: Int,
                  val throttle: Boolean, val partial: Boolean) {
    val total: Int get() = tests.sumOf { it.score }

    /** Slowest graph point as a percentage of the fastest one. */
    val stability: Int get() {
        val s = tests.firstOrNull()?.series ?: return 0
        val max = s.maxOrNull() ?: return 0
        return if (max > 0f) Math.round(s.minOrNull()!! / max * 100f) else 0
    }
}

object Benchmark {
    const val WARMUP_S = 2.0
    const val POINTS_PER_FPS = 20
    /** every device renders this many pixels, whatever its screen */
    const val PIXELS = 1080 * 1920

    val score = BenchPlan(listOf(
        BenchTest("Геометрия", MapType.CITY, 20_000) { shadows = true },
        BenchTest("Каскадные тени", MapType.FOREST, 8_000) { cascades = true; motion = true; culling = true },
        BenchTest("Отражения и bloom", MapType.LAKE, 5_000) { reflections = true; bloom = true },
        BenchTest("Пиксельный шейдер", MapType.DUNGEON, 3_000) { heavy = 2 },
        BenchTest("Частицы", MapType.SPACE, 2_000) { partMode = 1; partCount = 300_000 },
        BenchTest("Физика CPU", MapType.DESERT, 2_000) { physics = 5_000 },
    ), measureS = 8.0, bucketS = 0.5, throttle = false)

    /** One heavy scene for five minutes: shows how much the device slows down when hot. */
    val throttle = BenchPlan(listOf(
        BenchTest("Троттлинг", MapType.PC, 8_000) {
            cascades = true; heavy = 1; bloom = true; partMode = 1; partCount = 100_000; physics = 2_000
        },
    ), measureS = 300.0, bucketS = 5.0, throttle = true)

    /** Screen-shaped size with about [PIXELS] pixels. */
    fun renderSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        val w = Math.round(Math.sqrt(PIXELS.toDouble() * screenW / screenH)).toInt()
        return w to Math.round(PIXELS.toDouble() / w).toInt()
    }

    /** Average and 1% low FPS from frame times in nanoseconds. */
    fun summarize(title: String, ns: LongArray, series: FloatArray): TestResult {
        if (ns.isEmpty()) return TestResult(title, 0.0, 0.0, series)
        val a = ns.sortedArray()
        val k = maxOf(1, a.size / 100)
        var tail = 0.0
        for (i in 0 until k) tail += a[a.size - 1 - i]
        return TestResult(title, a.size * 1e9 / a.sum(), k * 1e9 / tail, series)
    }
}
