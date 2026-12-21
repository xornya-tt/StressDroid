package com.example.stress

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/** Column-major 4x4 matrices, same convention as android.opengl.Matrix (pure Kotlin, testable on a JVM). */
object Mat4 {
    fun identity(m: FloatArray) {
        for (i in 0..15) m[i] = 0f
        m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f
    }

    /** out = a * b (out must not alias a or b) */
    fun mul(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (c in 0..3) for (r in 0..3) {
            var s = 0f
            for (k in 0..3) s += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = s
        }
    }

    fun perspective(m: FloatArray, fovyDeg: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / tan(Math.toRadians(fovyDeg.toDouble()) / 2.0).toFloat()
        for (i in 0..15) m[i] = 0f
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / (near - far)
        m[11] = -1f
        m[14] = 2f * far * near / (near - far)
    }

    fun ortho(m: FloatArray, l: Float, r: Float, b: Float, t: Float, n: Float, f: Float) {
        for (i in 0..15) m[i] = 0f
        m[0] = 2f / (r - l)
        m[5] = 2f / (t - b)
        m[10] = -2f / (f - n)
        m[12] = -(r + l) / (r - l)
        m[13] = -(t + b) / (t - b)
        m[14] = -(f + n) / (f - n)
        m[15] = 1f
    }

    fun lookAt(m: FloatArray, ex: Float, ey: Float, ez: Float, cx: Float, cy: Float, cz: Float,
               ux: Float, uy: Float, uz: Float) {
        var fx = cx - ex; var fy = cy - ey; var fz = cz - ez
        val fl = 1f / sqrt(fx * fx + fy * fy + fz * fz)
        fx *= fl; fy *= fl; fz *= fl
        var sx = fy * uz - fz * uy; var sy = fz * ux - fx * uz; var sz = fx * uy - fy * ux
        val sl = 1f / sqrt(sx * sx + sy * sy + sz * sz)
        sx *= sl; sy *= sl; sz *= sl
        val tx = sy * fz - sz * fy; val ty = sz * fx - sx * fz; val tz = sx * fy - sy * fx
        m[0] = sx; m[1] = tx; m[2] = -fx; m[3] = 0f
        m[4] = sy; m[5] = ty; m[6] = -fy; m[7] = 0f
        m[8] = sz; m[9] = tz; m[10] = -fz; m[11] = 0f
        m[12] = -(sx * ex + sy * ey + sz * ez)
        m[13] = -(tx * ex + ty * ey + tz * ez)
        m[14] = fx * ex + fy * ey + fz * ez
        m[15] = 1f
    }

    /** Gauss-Jordan inverse in double precision. Returns false if singular. */
    fun invert(out: FloatArray, m: FloatArray): Boolean {
        val a = Array(4) { r -> DoubleArray(8) { c -> if (c < 4) m[c * 4 + r].toDouble() else if (c - 4 == r) 1.0 else 0.0 } }
        for (col in 0..3) {
            var piv = col
            for (r in col + 1..3) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-12) return false
            val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
            val d = a[col][col]
            for (c in 0..7) a[col][c] /= d
            for (r in 0..3) if (r != col) {
                val f = a[r][col]
                if (f != 0.0) for (c in 0..7) a[r][c] -= f * a[col][c]
            }
        }
        for (r in 0..3) for (c in 0..3) out[c * 4 + r] = a[r][c + 4].toFloat()
        return true
    }

    /** out[0..3] = m * (x,y,z,w) */
    fun transform(m: FloatArray, x: Float, y: Float, z: Float, w: Float, out: FloatArray) {
        for (r in 0..3) out[r] = m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r] * w
    }
}

/** Six frustum planes extracted from a view-projection (or ortho light) matrix. */
class Frustum {
    val p = FloatArray(24)

    fun set(m: FloatArray) {
        fun row(i: Int, k: Int) = m[k * 4 + i]
        // plane = row3 +/- row_i
        var o = 0
        for (i in 0..2) for (sign in intArrayOf(1, -1)) {
            for (k in 0..3) p[o + k] = row(3, k) + sign * row(i, k)
            o += 4
        }
    }

    fun visible(minX: Float, maxX: Float, minY: Float, maxY: Float, minZ: Float, maxZ: Float): Boolean {
        var o = 0
        for (i in 0..5) {
            val a = p[o]; val b = p[o + 1]; val c = p[o + 2]; val d = p[o + 3]
            val px = if (a >= 0f) maxX else minX
            val py = if (b >= 0f) maxY else minY
            val pz = if (c >= 0f) maxZ else minZ
            if (a * px + b * py + c * pz + d < 0f) return false
            o += 4
        }
        return true
    }
}

/**
 * Shadow cascade fitting: a bounding sphere around each camera frustum slice, snapped to the shadow texel grid.
 * Writes 16 floats per cascade into [outVP] and a normalized-depth bias into [outBias].
 */
object Cascades {
    private val v0 = FloatArray(16)
    private val proj = FloatArray(16)
    private val t = FloatArray(4)

    fun lightMatrix(outVP: FloatArray, off: Int, lx: Float, ly: Float, lz: Float,
                    cx: Float, cy: Float, cz: Float, radius: Float, margin: Float, texRes: Int): Float {
        Mat4.lookAt(v0, 0f, 0f, 0f, -lx, -ly, -lz, 0f, 1f, 0f)
        Mat4.transform(v0, cx, cy, cz, 1f, t)
        val texel = 2f * radius / texRes
        val sx = Math.floor((t[0] / texel).toDouble()).toFloat() * texel
        val sy = Math.floor((t[1] / texel).toDouble()).toFloat() * texel
        val dC = -t[2]
        val near = dC - radius - margin
        val far = dC + radius
        Mat4.ortho(proj, sx - radius, sx + radius, sy - radius, sy + radius, near, far)
        val tmp = FloatArray(16)
        Mat4.mul(tmp, proj, v0)
        System.arraycopy(tmp, 0, outVP, off, 16)
        val range = far - near
        val worldBias = maxOf(texel * 2f, .03f)
        return worldBias / range
    }

    /**
     * @param splits receives the end depth of cascade 0 and 1
     * @return number of cascades written
     */
    fun fit(outVP: FloatArray, outBias: FloatArray, splits: FloatArray, n: Int,
            cam: FloatArray, fwd: FloatArray, right: FloatArray, up: FloatArray,
            fovyDeg: Float, aspect: Float, near: Float, far: Float,
            lightDir: FloatArray, margin: Float, texRes: Int) {
        val lambda = .6f
        val ends = FloatArray(n + 1)
        ends[0] = near
        for (i in 1..n) {
            val f = i.toFloat() / n
            val log = near * Math.pow((far / near).toDouble(), f.toDouble()).toFloat()
            val uni = near + (far - near) * f
            ends[i] = lambda * log + (1 - lambda) * uni
        }
        val tanH = tan(Math.toRadians(fovyDeg.toDouble()) / 2.0).toFloat()
        for (ci in 0 until n) {
            val a = ends[ci]; val b = ends[ci + 1]
            val cs = FloatArray(24); var k = 0
            for (d in floatArrayOf(a, b)) {
                val hh = d * tanH; val hw = hh * aspect
                for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                    for (j in 0..2) cs[k++] = cam[j] + fwd[j] * d + right[j] * hw * sx + up[j] * hh * sy
                }
            }
            var mx = 0f; var my = 0f; var mz = 0f
            for (j in 0 until 8) { mx += cs[j * 3]; my += cs[j * 3 + 1]; mz += cs[j * 3 + 2] }
            mx /= 8f; my /= 8f; mz /= 8f
            var r = 0f
            for (j in 0 until 8) {
                val dx = cs[j * 3] - mx; val dy = cs[j * 3 + 1] - my; val dz = cs[j * 3 + 2] - mz
                r = maxOf(r, sqrt(dx * dx + dy * dy + dz * dz))
            }
            r = Math.ceil((r * 16f).toDouble()).toFloat() / 16f   // stable radius
            outBias[ci] = lightMatrix(outVP, ci * 16, lightDir[0], lightDir[1], lightDir[2], mx, my, mz, r, margin, texRes)
        }
        if (n > 1) { splits[0] = ends[1]; splits[1] = ends[2] }
    }
}
