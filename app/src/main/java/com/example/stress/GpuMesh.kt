package com.example.stress

import android.opengl.GLES20.*
import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Chunk grid size (CG x CG cells over the XZ plane) used for frustum culling and LOD selection. */
const val CG = 16

/**
 * Per-instance data (12 floats each) of one model type, sorted into XZ chunks so that
 * a chunk is one contiguous range that can be culled / drawn with its own LOD.
 */
class InstBuf {
    val vbo = IntArray(1)
    var count = 0
    val cStart = IntArray(CG * CG + 1)
    val minX = FloatArray(CG * CG); val maxX = FloatArray(CG * CG)
    val minY = FloatArray(CG * CG); val maxY = FloatArray(CG * CG)
    val minZ = FloatArray(CG * CG); val maxZ = FloatArray(CG * CG)
    private var dynBuf: FloatBuffer? = null

    init { glGenBuffers(1, vbo, 0) }

    // Stable hash-based thinning: the same instances stay when the fraction changes.
    private fun keep(i: Int, thr: Int) = (((i * -1640531535) ushr 8) and 0xFFFFFF) < thr

    /** Upload a generated map: keeps [fraction] of the instances and sorts them into chunks. */
    fun upload(f: FBuf, fraction: Float, ext: Float) {
        val total = f.count
        val a = f.a
        val all = fraction >= .999f
        val thr = (fraction * 0xFFFFFF).toInt()
        val counts = IntArray(CG * CG)
        val chunk = IntArray(total)
        var cnt = 0
        val inv = CG / (2f * ext)
        for (i in 0 until total) {
            if (!all && !keep(i, thr)) { chunk[i] = -1; continue }
            val o = i * 12
            val cx = ((a[o] + ext) * inv).toInt().coerceIn(0, CG - 1)
            val cz = ((a[o + 2] + ext) * inv).toInt().coerceIn(0, CG - 1)
            val c = cz * CG + cx
            chunk[i] = c; counts[c]++; cnt++
        }
        cStart[0] = 0
        for (c in 0 until CG * CG) cStart[c + 1] = cStart[c] + counts[c]
        val fill = cStart.copyOf()
        java.util.Arrays.fill(minX, Float.MAX_VALUE); java.util.Arrays.fill(minY, Float.MAX_VALUE); java.util.Arrays.fill(minZ, Float.MAX_VALUE)
        java.util.Arrays.fill(maxX, -Float.MAX_VALUE); java.util.Arrays.fill(maxY, -Float.MAX_VALUE); java.util.Arrays.fill(maxZ, -Float.MAX_VALUE)
        val buf = ByteBuffer.allocateDirect(maxOf(cnt * 12, 1) * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until total) {
            val c = chunk[i]
            if (c < 0) continue
            val o = i * 12
            buf.position(fill[c] * 12)
            buf.put(a, o, 12)
            fill[c]++
            val r = .75f * maxOf(a[o + 4], a[o + 5], a[o + 6]) + .6f
            if (a[o] - r < minX[c]) minX[c] = a[o] - r
            if (a[o] + r > maxX[c]) maxX[c] = a[o] + r
            if (a[o + 1] - r < minY[c]) minY[c] = a[o + 1] - r
            if (a[o + 1] + r > maxY[c]) maxY[c] = a[o + 1] + r
            if (a[o + 2] - r < minZ[c]) minZ[c] = a[o + 2] - r
            if (a[o + 2] + r > maxZ[c]) maxZ[c] = a[o + 2] + r
        }
        buf.position(0)
        count = cnt
        glBindBuffer(GL_ARRAY_BUFFER, vbo[0])
        glBufferData(GL_ARRAY_BUFFER, cnt * 48, buf, GL_STATIC_DRAW)
    }

    /** Dynamic data (physics bodies): re-uploaded every frame, no chunks. */
    fun updateDynamic(src: FloatArray, n: Int) {
        val need = maxOf(n * 12, 1)
        var b = dynBuf
        if (b == null || b.capacity() < need) {
            b = ByteBuffer.allocateDirect(need * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            dynBuf = b
        }
        b!!.clear()
        b.put(src, 0, n * 12)
        b.flip()
        count = n
        glBindBuffer(GL_ARRAY_BUFFER, vbo[0])
        glBufferData(GL_ARRAY_BUFFER, n * 48, b, GL_STREAM_DRAW)
    }
}

/** One mesh (one LOD level). Its instance attributes (locations 2..4) read from a shared [InstBuf]. */
class GpuMesh(m: MeshData, private val ib: InstBuf) {
    val vao = IntArray(1); val bufs = IntArray(2)
    val indexCount = m.indices.size
    private val indexType = if (m.vertices.size / 6 > 65535) GL_UNSIGNED_INT else GL_UNSIGNED_SHORT

    init {
        glGenVertexArrays(1, vao, 0); glBindVertexArray(vao[0])
        glGenBuffers(2, bufs, 0)
        val vb = ByteBuffer.allocateDirect(m.vertices.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().put(m.vertices).also { it.position(0) }
        glBindBuffer(GL_ARRAY_BUFFER, bufs[0])
        glBufferData(GL_ARRAY_BUFFER, m.vertices.size * 4, vb, GL_STATIC_DRAW)
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0)
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, 24, 12)

        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, bufs[1])
        if (indexType == GL_UNSIGNED_INT) {
            val ib32 = ByteBuffer.allocateDirect(m.indices.size * 4).order(ByteOrder.nativeOrder())
                .asIntBuffer().put(m.indices).also { it.position(0) }
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, m.indices.size * 4, ib32, GL_STATIC_DRAW)
        } else {
            val ib16 = ByteBuffer.allocateDirect(m.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            for (v in m.indices) ib16.put(v.toShort())
            ib16.position(0)
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, m.indices.size * 2, ib16, GL_STATIC_DRAW)
        }

        glBindBuffer(GL_ARRAY_BUFFER, ib.vbo[0])
        for (loc in 2..4) {
            glEnableVertexAttribArray(loc)
            glVertexAttribPointer(loc, 4, GL_FLOAT, false, 48, (loc - 2) * 16)
            glVertexAttribDivisor(loc, 1)
        }
        glBindVertexArray(0)
    }

    val triangles: Int get() = indexCount / 3

    /** Draw [count] instances starting at instance [first] of the shared instance buffer. */
    fun draw(first: Int, count: Int) {
        if (count <= 0) return
        glBindVertexArray(vao[0])
        glBindBuffer(GL_ARRAY_BUFFER, ib.vbo[0])
        for (loc in 2..4) glVertexAttribPointer(loc, 4, GL_FLOAT, false, 48, first * 48 + (loc - 2) * 16)
        glDrawElementsInstanced(GL_TRIANGLES, indexCount, indexType, 0, count)
    }
}

/** A model type: its instances plus a chain of LOD meshes (index 0 = most detailed). */
class Model(val ib: InstBuf, var lods: List<GpuMesh>)
