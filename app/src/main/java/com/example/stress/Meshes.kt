package com.example.stress

import kotlin.math.*

class MeshData(val vertices: FloatArray, val indices: IntArray)

// Vertex format: x,y,z, nx,ny,nz
object Meshes {
    private fun v(l: MutableList<Float>, p: FloatArray, n: FloatArray) {
        l.addAll(p.toList()); l.addAll(n.toList())
    }

    fun circle(seg: Int = 24): MeshData {
        val vs = mutableListOf<Float>(); val ix = mutableListOf<Int>()
        v(vs, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 1f))
        for (i in 0..seg) {
            val a = (2 * PI * i / seg).toFloat()
            v(vs, floatArrayOf(cos(a) * .5f, sin(a) * .5f, 0f), floatArrayOf(0f, 0f, 1f))
        }
        for (i in 1..seg) { ix.add(0); ix.add(i); ix.add(i + 1) }
        return MeshData(vs.toFloatArray(), ix.toIntArray())
    }

    fun square(): MeshData {
        val vs = mutableListOf<Float>()
        val n = floatArrayOf(0f, 0f, 1f)
        v(vs, floatArrayOf(-.5f, -.5f, 0f), n); v(vs, floatArrayOf(.5f, -.5f, 0f), n)
        v(vs, floatArrayOf(.5f, .5f, 0f), n); v(vs, floatArrayOf(-.5f, .5f, 0f), n)
        return MeshData(vs.toFloatArray(), intArrayOf(0, 1, 2, 0, 2, 3))
    }

    fun triangle(): MeshData {
        val vs = mutableListOf<Float>()
        val n = floatArrayOf(0f, 0f, 1f)
        v(vs, floatArrayOf(-.5f, -.5f, 0f), n); v(vs, floatArrayOf(.5f, -.5f, 0f), n)
        v(vs, floatArrayOf(0f, .5f, 0f), n)
        return MeshData(vs.toFloatArray(), intArrayOf(0, 1, 2))
    }

    fun box(sx: Float = 1f, sy: Float = .6f, sz: Float = .4f): MeshData {
        val vs = mutableListOf<Float>(); val ix = mutableListOf<Int>()
        val faces = listOf(
            floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f),
            floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f)
        )
        for (n in faces) {
            val up = if (abs(n[1]) > .5f) floatArrayOf(0f, 0f, 1f) else floatArrayOf(0f, 1f, 0f)
            val r = floatArrayOf(
                up[1] * n[2] - up[2] * n[1], up[2] * n[0] - up[0] * n[2], up[0] * n[1] - up[1] * n[0])
            val base = (vs.size / 6)
            for ((a, b) in listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1)) {
                val p = FloatArray(3) { k -> (n[k] + r[k] * a + up[k] * b) * .5f }
                v(vs, floatArrayOf(p[0] * sx, p[1] * sy, p[2] * sz), n)
            }
            ix.add(base); ix.add(base + 1); ix.add(base + 2)
            ix.add(base); ix.add(base + 2); ix.add(base + 3)
        }
        return MeshData(vs.toFloatArray(), ix.toIntArray())
    }

    private fun sphereLike(lat: Int, lon: Int, radius: (Float, Float) -> Float): MeshData {
        val vs = mutableListOf<Float>(); val ix = mutableListOf<Int>()
        for (i in 0..lat) {
            val t = PI.toFloat() * i / lat
            for (j in 0..lon) {
                val p = (2 * PI * j / lon).toFloat()
                val dx = sin(t) * cos(p); val dy = cos(t); val dz = sin(t) * sin(p)
                val r = radius(t, p) * .5f
                v(vs, floatArrayOf(dx * r, dy * r, dz * r), floatArrayOf(dx, dy, dz))
            }
        }
        for (i in 0 until lat) for (j in 0 until lon) {
            val a = i * (lon + 1) + j; val b = a + lon + 1
            ix.add(a); ix.add(b); ix.add(a + 1)
            ix.add(a + 1); ix.add(b); ix.add(b + 1)
        }
        return MeshData(vs.toFloatArray(), ix.toIntArray())
    }

    /** Unit sphere, diameter 1. */
    fun sphere(lat: Int = 16, lon: Int = 24): MeshData = sphereLike(lat, lon) { _, _ -> 1f }

    /** Cylinder along Y: diameter 1, height 1, centered at the origin. */
    fun cylinder(seg: Int = 16): MeshData {
        val vs = mutableListOf<Float>(); val ix = mutableListOf<Int>()
        for (i in 0..seg) {
            val a = (2 * PI * i / seg).toFloat()
            val c = cos(a); val s = sin(a)
            v(vs, floatArrayOf(c * .5f, -.5f, s * .5f), floatArrayOf(c, 0f, s))
            v(vs, floatArrayOf(c * .5f, .5f, s * .5f), floatArrayOf(c, 0f, s))
        }
        for (i in 0 until seg) {
            val a = i * 2
            ix.add(a); ix.add(a + 1); ix.add(a + 2)
            ix.add(a + 2); ix.add(a + 1); ix.add(a + 3)
        }
        for (cap in intArrayOf(1, -1)) {
            val base = vs.size / 6
            val n = floatArrayOf(0f, cap.toFloat(), 0f)
            v(vs, floatArrayOf(0f, .5f * cap, 0f), n)
            for (i in 0..seg) {
                val a = (2 * PI * i / seg).toFloat()
                v(vs, floatArrayOf(cos(a) * .5f, .5f * cap, sin(a) * .5f), n)
            }
            for (i in 1..seg) { ix.add(base); ix.add(base + i); ix.add(base + i + 1) }
        }
        return MeshData(vs.toFloatArray(), ix.toIntArray())
    }

    // Placeholder monkey: sphere with ears and snout (replace with Suzanne.obj if desired)
    fun monkey(lat: Int = 24, lon: Int = 32): MeshData = sphereLike(lat, lon) { t, p ->
        val pi = PI.toFloat()
        val ear = exp(-((t - 1.5f).pow(2) / .08f)) * (exp(-(p.pow(2)) / .1f) + exp(-((p - pi).pow(2)) / .1f))
        val snout = exp(-((t - 1.7f).pow(2) / .15f) - ((p - 1.57f).pow(2) / .15f))
        1f + ear * .5f + snout * .3f
    }

    // Placeholder teapot: body of revolution + spout, handle, lid
    fun teapot(lat: Int = 24, lon: Int = 32): MeshData = sphereLike(lat, lon) { t, p ->
        val pi = PI.toFloat()
        val body = 1f + .1f * sin(t * 2)
        val spout = exp(-((t - 1.6f).pow(2) / .05f) - (p.pow(2) / .1f)) * .6f
        val handle = exp(-((t - 1.6f).pow(2) / .1f) - ((p - pi).pow(2) / .15f)) * .5f
        val lid = exp(-(t.pow(2) / .03f)) * .3f
        body + spout + handle + lid
    }

    /** Level-of-detail chain (index 0 = full detail) for a mesh slot, see MapGen slot constants. */
    fun lods(slot: Int): List<MeshData> = when (slot) {
        0 -> listOf(circle(24), circle(10), circle(6))
        1, 6 -> listOf(square())
        2 -> listOf(triangle())
        3 -> listOf(box())
        4 -> listOf(monkey(24, 32), monkey(12, 16), monkey(6, 8))
        5 -> listOf(teapot(24, 32), teapot(12, 16), teapot(6, 8))
        7 -> listOf(sphere(16, 24), sphere(8, 12), sphere(4, 6))
        8 -> listOf(cylinder(16), cylinder(8), cylinder(5))
        else -> listOf(box())
    }
}
