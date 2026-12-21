package com.example.stress

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** CPU rigid-ish spheres (diameter 1) with a spatial hash for collisions. Pure Kotlin, used as a CPU load. */
class Physics {
    var n = 0; private set
    var bound = 20f; private set
    private var x = FloatArray(0); private var y = FloatArray(0); private var z = FloatArray(0)
    private var vx = FloatArray(0); private var vy = FloatArray(0); private var vz = FloatArray(0)
    private var head = IntArray(0); private var next = IntArray(0)
    private var mask = 0

    fun reset(count: Int, seed: Int = 3) {
        n = count
        x = FloatArray(n); y = FloatArray(n); z = FloatArray(n)
        vx = FloatArray(n); vy = FloatArray(n); vz = FloatArray(n)
        next = IntArray(n)
        var size = 64
        while (size < n * 2) size = size shl 1
        head = IntArray(size); mask = size - 1
        bound = (sqrt(n.toFloat()) * .5f).coerceIn(8f, 60f)
        val layers = maxOf(10f, n / (bound * bound * .5f))
        val rnd = kotlin.random.Random(seed)
        for (i in 0 until n) {
            x[i] = (rnd.nextFloat() - .5f) * 2f * bound * .9f
            z[i] = (rnd.nextFloat() - .5f) * 2f * bound * .9f
            y[i] = 2f + rnd.nextFloat() * layers
            vx[i] = (rnd.nextFloat() - .5f) * 2f
            vz[i] = (rnd.nextFloat() - .5f) * 2f
        }
    }

    private fun cell(v: Float) = Math.floor(v.toDouble()).toInt()
    private fun hash(a: Int, b: Int, c: Int) = ((a * 73856093) xor (b * 19349663) xor (c * 83492791)) and mask

    fun step(dtIn: Float) {
        if (n == 0) return
        val dt = minOf(dtIn, 1f / 30f)
        val b = bound
        for (i in 0 until n) {
            vy[i] -= 9.8f * dt
            x[i] += vx[i] * dt; y[i] += vy[i] * dt; z[i] += vz[i] * dt
            if (y[i] < .5f) {
                y[i] = .5f
                if (vy[i] < 0f) vy[i] = -vy[i] * .4f
                vx[i] *= .985f; vz[i] *= .985f
            }
            if (x[i] < -b) { x[i] = -b; vx[i] = abs(vx[i]) * .5f } else if (x[i] > b) { x[i] = b; vx[i] = -abs(vx[i]) * .5f }
            if (z[i] < -b) { z[i] = -b; vz[i] = abs(vz[i]) * .5f } else if (z[i] > b) { z[i] = b; vz[i] = -abs(vz[i]) * .5f }
        }
        java.util.Arrays.fill(head, -1)
        for (i in 0 until n) {
            val h = hash(cell(x[i]), cell(y[i]), cell(z[i]))
            next[i] = head[h]; head[h] = i
        }
        for (i in 0 until n) {
            val cx = cell(x[i]); val cy = cell(y[i]); val cz = cell(z[i])
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                var j = head[hash(cx + dx, cy + dy, cz + dz)]
                while (j != -1) {
                    if (j > i) collide(i, j)
                    j = next[j]
                }
            }
        }
    }

    private fun collide(i: Int, j: Int) {
        val dx = x[i] - x[j]; val dy = y[i] - y[j]; val dz = z[i] - z[j]
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= 1f) return
        if (d2 < 1e-8f) { x[i] += .01f; return }
        val d = sqrt(d2)
        val nx = dx / d; val ny = dy / d; val nz = dz / d
        val push = (1f - d) * .5f
        x[i] += nx * push; y[i] += ny * push; z[i] += nz * push
        x[j] -= nx * push; y[j] -= ny * push; z[j] -= nz * push
        val vrel = (vx[i] - vx[j]) * nx + (vy[i] - vy[j]) * ny + (vz[i] - vz[j]) * nz
        if (vrel < 0f) {
            val imp = -(1f + .3f) * vrel * .5f
            vx[i] += imp * nx; vy[i] += imp * ny; vz[i] += imp * nz
            vx[j] -= imp * nx; vy[j] -= imp * ny; vz[j] -= imp * nz
        }
    }

    /** 12 floats per body: x,y,z,angle | sx,sy,sz,0 | r,g,b,0 */
    fun write(out: FloatArray) {
        for (i in 0 until n) {
            val o = i * 12
            out[o] = x[i]; out[o + 1] = y[i]; out[o + 2] = z[i]; out[o + 3] = 0f
            out[o + 4] = 1f; out[o + 5] = 1f; out[o + 6] = 1f; out[o + 7] = 0f
            out[o + 8] = .55f + .45f * sin(i * .37f)
            out[o + 9] = .55f + .45f * sin(i * .53f + 2f)
            out[o + 10] = .55f + .45f * sin(i * .71f + 4f)
            out[o + 11] = 0f
        }
    }
}
