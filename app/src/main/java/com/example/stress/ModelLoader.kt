package com.example.stress

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Minimal JSON reader (Map / List / Double / String / Boolean / null) so the loader has no Android dependency. */
object MiniJson {
    fun parse(s: String): Any? = P(s).let { it.ws(); it.value() }

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> num()
            }
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); i++ // ':'
                m[k] = value(); ws()
                if (s[i] == ',') { i++; continue }
                i++; return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                if (s[i] == ',') { i++; continue }
                i++; return l
            }
        }
        fun str(): String {
            val sb = StringBuilder(); i++
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> sb.append(s[i])
                    }
                } else sb.append(s[i])
                i++
            }
            i++; return sb.toString()
        }
        fun num(): Double {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(st, i).toDouble()
        }
    }
}

class FList(cap: Int = 1024) {
    var a = FloatArray(cap); var n = 0
    fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
}
class IList(cap: Int = 1024) {
    var a = IntArray(cap); var n = 0
    fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
}

object ModelLoader {
    /** Detects GLB by magic, otherwise treats the bytes as a Wavefront OBJ. */
    fun load(bytes: ByteArray, nameHint: String = ""): MeshData {
        val isGlb = bytes.size > 12 && bytes[0] == 'g'.code.toByte() && bytes[1] == 'l'.code.toByte() &&
            bytes[2] == 'T'.code.toByte() && bytes[3] == 'F'.code.toByte()
        val mesh = if (isGlb) parseGlb(bytes)
        else {
            if (nameHint.endsWith(".gltf", true)) throw IllegalArgumentException("Only binary .glb is supported, not .gltf")
            parseObj(String(bytes, Charsets.UTF_8))
        }
        return normalize(mesh)
    }

    /** Center at the origin and scale so the largest dimension is 1 (like the built-in meshes). */
    fun normalize(m: MeshData): MeshData {
        val v = m.vertices
        require(v.size >= 18 && m.indices.size >= 3) { "Model has no triangles" }
        var mnx = Float.MAX_VALUE; var mny = Float.MAX_VALUE; var mnz = Float.MAX_VALUE
        var mxx = -Float.MAX_VALUE; var mxy = -Float.MAX_VALUE; var mxz = -Float.MAX_VALUE
        var i = 0
        while (i < v.size) {
            mnx = min(mnx, v[i]); mxx = max(mxx, v[i])
            mny = min(mny, v[i + 1]); mxy = max(mxy, v[i + 1])
            mnz = min(mnz, v[i + 2]); mxz = max(mxz, v[i + 2])
            i += 6
        }
        val cx = (mnx + mxx) / 2; val cy = (mny + mxy) / 2; val cz = (mnz + mxz) / 2
        val dim = max(mxx - mnx, max(mxy - mny, mxz - mnz))
        val k = if (dim > 1e-9f) 1f / dim else 1f
        val out = FloatArray(v.size)
        i = 0
        while (i < v.size) {
            out[i] = (v[i] - cx) * k; out[i + 1] = (v[i + 1] - cy) * k; out[i + 2] = (v[i + 2] - cz) * k
            out[i + 3] = v[i + 3]; out[i + 4] = v[i + 4]; out[i + 5] = v[i + 5]
            i += 6
        }
        return MeshData(out, m.indices)
    }

    // ---------------------------------------------------------------- OBJ
    fun parseObj(text: String): MeshData {
        val pos = FList(); val nrm = FList()
        val verts = FList(); val idx = IList()
        val auto = ArrayList<Boolean>()
        val map = HashMap<Long, Int>()

        fun resolve(tok: String, count: Int): Int {
            if (tok.isEmpty()) return -1
            val v = tok.toInt()
            return if (v < 0) count + v else v - 1
        }

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line[0] == '#') continue
            val t = line.split(Regex("\\s+"))
            when (t[0]) {
                "v" -> { pos.add(t[1].toFloat()); pos.add(t[2].toFloat()); pos.add(t[3].toFloat()) }
                "vn" -> { nrm.add(t[1].toFloat()); nrm.add(t[2].toFloat()); nrm.add(t[3].toFloat()) }
                "f" -> {
                    val corner = IntArray(t.size - 1)
                    for (k in 1 until t.size) {
                        val parts = t[k].split("/")
                        val vi = resolve(parts[0], pos.n / 3)
                        val ni = if (parts.size >= 3) resolve(parts[2], nrm.n / 3) else -1
                        require(vi >= 0 && vi < pos.n / 3) { "Bad vertex index in OBJ" }
                        val key = vi.toLong() * 1_000_003L + (ni + 1)
                        corner[k - 1] = map.getOrPut(key) {
                            val id = verts.n / 6
                            verts.add(pos.a[vi * 3]); verts.add(pos.a[vi * 3 + 1]); verts.add(pos.a[vi * 3 + 2])
                            if (ni >= 0 && ni < nrm.n / 3) {
                                verts.add(nrm.a[ni * 3]); verts.add(nrm.a[ni * 3 + 1]); verts.add(nrm.a[ni * 3 + 2])
                                auto.add(false)
                            } else {
                                verts.add(0f); verts.add(0f); verts.add(0f); auto.add(true)
                            }
                            id
                        }
                    }
                    for (k in 1 until corner.size - 1) { idx.add(corner[0]); idx.add(corner[k]); idx.add(corner[k + 1]) }
                }
            }
        }
        val vertsArr = verts.a.copyOf(verts.n)
        val idxArr = idx.a.copyOf(idx.n)
        fillMissingNormals(vertsArr, idxArr, auto.toBooleanArray())
        return MeshData(vertsArr, idxArr)
    }

    /** Smooth normals for vertices flagged in [auto] (area-weighted face normals). */
    fun fillMissingNormals(v: FloatArray, idx: IntArray, auto: BooleanArray) {
        if (auto.none { it }) return
        var t = 0
        while (t + 2 < idx.size) {
            val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
            val ux = v[b * 6] - v[a * 6]; val uy = v[b * 6 + 1] - v[a * 6 + 1]; val uz = v[b * 6 + 2] - v[a * 6 + 2]
            val wx = v[c * 6] - v[a * 6]; val wy = v[c * 6 + 1] - v[a * 6 + 1]; val wz = v[c * 6 + 2] - v[a * 6 + 2]
            val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
            for (q in intArrayOf(a, b, c)) if (auto[q]) { v[q * 6 + 3] += nx; v[q * 6 + 4] += ny; v[q * 6 + 5] += nz }
            t += 3
        }
        for (q in auto.indices) if (auto[q]) {
            val nx = v[q * 6 + 3]; val ny = v[q * 6 + 4]; val nz = v[q * 6 + 5]
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 1e-12f) { v[q * 6 + 3] = nx / l; v[q * 6 + 4] = ny / l; v[q * 6 + 5] = nz / l }
            else { v[q * 6 + 3] = 0f; v[q * 6 + 4] = 1f; v[q * 6 + 5] = 0f }
        }
    }

    // ---------------------------------------------------------------- GLB
    @Suppress("UNCHECKED_CAST")
    fun parseGlb(b: ByteArray): MeshData {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        require(bb.getInt(0) == 0x46546C67) { "Not a GLB file" }
        var off = 12
        var json = ""; var binOff = -1
        while (off + 8 <= b.size) {
            val len = bb.getInt(off); val type = bb.getInt(off + 4); val st = off + 8
            if (type == 0x4E4F534A) json = String(b, st, len, Charsets.UTF_8)
            else if (type == 0x004E4942 && binOff < 0) binOff = st
            off = st + ((len + 3) and 3.inv())
        }
        require(json.isNotEmpty()) { "GLB has no JSON chunk" }
        val root = MiniJson.parse(json) as Map<String, Any?>
        val exts = (root["extensionsRequired"] as? List<Any?>)?.map { it.toString() } ?: emptyList()
        require(exts.none { it.contains("draco", true) }) { "Draco-compressed models are not supported" }
        val accessors = root["accessors"] as? List<Map<String, Any?>> ?: emptyList()
        val views = root["bufferViews"] as? List<Map<String, Any?>> ?: emptyList()
        val meshes = root["meshes"] as? List<Map<String, Any?>> ?: emptyList()
        val nodes = root["nodes"] as? List<Map<String, Any?>> ?: emptyList()
        require(binOff >= 0 || accessors.isEmpty()) { "GLB has no binary chunk" }

        fun num(m: Map<String, Any?>, k: String, d: Int = 0) = (m[k] as? Double)?.toInt() ?: d

        fun readAccessor(ai: Int): Triple<Int, Int, FloatArray> { // count, components, data as floats
            val acc = accessors[ai]
            val count = num(acc, "count")
            val comps = when (acc["type"] as String) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> throw IllegalArgumentException("accessor type")
            }
            val ctype = num(acc, "componentType")
            val csize = when (ctype) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
            val out = FloatArray(count * comps)
            if (acc["bufferView"] == null) return Triple(count, comps, out)
            val view = views[num(acc, "bufferView")]
            val base = binOff + num(view, "byteOffset") + num(acc, "byteOffset")
            val stride = num(view, "byteStride").let { if (it == 0) comps * csize else it }
            val norm = acc["normalized"] == true
            for (i in 0 until count) for (c in 0 until comps) {
                val p = base + i * stride + c * csize
                out[i * comps + c] = when (ctype) {
                    5126 -> bb.getFloat(p)
                    5121 -> (bb.get(p).toInt() and 0xFF).let { if (norm) it / 255f else it.toFloat() }
                    5123 -> (bb.getShort(p).toInt() and 0xFFFF).let { if (norm) it / 65535f else it.toFloat() }
                    5125 -> (bb.getInt(p).toLong() and 0xFFFFFFFFL).toFloat()
                    5120 -> bb.get(p).toFloat().let { if (norm) max(it / 127f, -1f) else it }
                    5122 -> bb.getShort(p).toFloat().let { if (norm) max(it / 32767f, -1f) else it }
                    else -> throw IllegalArgumentException("componentType $ctype")
                }
            }
            return Triple(count, comps, out)
        }

        fun readIndices(ai: Int): IntArray {
            val acc = accessors[ai]
            val count = num(acc, "count")
            val ctype = num(acc, "componentType")
            val view = views[num(acc, "bufferView")]
            val base = binOff + num(view, "byteOffset") + num(acc, "byteOffset")
            val csize = when (ctype) { 5121 -> 1; 5123 -> 2; else -> 4 }
            val stride = num(view, "byteStride").let { if (it == 0) csize else it }
            return IntArray(count) { i ->
                val p = base + i * stride
                when (ctype) {
                    5121 -> bb.get(p).toInt() and 0xFF
                    5123 -> bb.getShort(p).toInt() and 0xFFFF
                    else -> bb.getInt(p)
                }
            }
        }

        val verts = FList(); val idx = IList()

        fun addMesh(mi: Int, w: FloatArray) {
            val prims = meshes[mi]["primitives"] as? List<Map<String, Any?>> ?: return
            for (pr in prims) {
                if (num(pr, "mode", 4) != 4) continue
                val attrs = pr["attributes"] as Map<String, Any?>
                val pa = attrs["POSITION"] as? Double ?: continue
                val (vc, _, p) = readAccessor(pa.toInt())
                val nAcc = attrs["NORMAL"] as? Double
                val nrm = nAcc?.let { readAccessor(it.toInt()).third }
                val ind = (pr["indices"] as? Double)?.let { readIndices(it.toInt()) } ?: IntArray(vc) { it }
                val baseV = verts.n / 6
                val local = FloatArray(vc * 6)
                val auto = BooleanArray(vc) { nrm == null }
                for (i in 0 until vc) {
                    val x = p[i * 3]; val y = p[i * 3 + 1]; val z = p[i * 3 + 2]
                    local[i * 6] = w[0] * x + w[4] * y + w[8] * z + w[12]
                    local[i * 6 + 1] = w[1] * x + w[5] * y + w[9] * z + w[13]
                    local[i * 6 + 2] = w[2] * x + w[6] * y + w[10] * z + w[14]
                    if (nrm != null) {
                        val nx = nrm[i * 3]; val ny = nrm[i * 3 + 1]; val nz = nrm[i * 3 + 2]
                        val tx = w[0] * nx + w[4] * ny + w[8] * nz
                        val ty = w[1] * nx + w[5] * ny + w[9] * nz
                        val tz = w[2] * nx + w[6] * ny + w[10] * nz
                        val l = sqrt(tx * tx + ty * ty + tz * tz).let { if (it > 1e-12f) it else 1f }
                        local[i * 6 + 3] = tx / l; local[i * 6 + 4] = ty / l; local[i * 6 + 5] = tz / l
                    }
                }
                val safe = IntArray(ind.size - ind.size % 3) { ind[it].coerceIn(0, vc - 1) }
                fillMissingNormals(local, safe, auto)
                for (f in local) verts.add(f)
                for (q in safe) idx.add(q + baseV)
            }
        }

        fun nodeMatrix(n: Map<String, Any?>): FloatArray {
            val m = FloatArray(16)
            (n["matrix"] as? List<Any?>)?.let { l -> if (l.size == 16) { for (i in 0..15) m[i] = (l[i] as Double).toFloat(); return m } }
            val t = (n["translation"] as? List<Any?>)?.map { (it as Double).toFloat() } ?: listOf(0f, 0f, 0f)
            val r = (n["rotation"] as? List<Any?>)?.map { (it as Double).toFloat() } ?: listOf(0f, 0f, 0f, 1f)
            val s = (n["scale"] as? List<Any?>)?.map { (it as Double).toFloat() } ?: listOf(1f, 1f, 1f)
            val x = r[0]; val y = r[1]; val z = r[2]; val w = r[3]
            val r00 = 1 - 2 * (y * y + z * z); val r01 = 2 * (x * y - z * w); val r02 = 2 * (x * z + y * w)
            val r10 = 2 * (x * y + z * w); val r11 = 1 - 2 * (x * x + z * z); val r12 = 2 * (y * z - x * w)
            val r20 = 2 * (x * z - y * w); val r21 = 2 * (y * z + x * w); val r22 = 1 - 2 * (x * x + y * y)
            m[0] = r00 * s[0]; m[1] = r10 * s[0]; m[2] = r20 * s[0]
            m[4] = r01 * s[1]; m[5] = r11 * s[1]; m[6] = r21 * s[1]
            m[8] = r02 * s[2]; m[9] = r12 * s[2]; m[10] = r22 * s[2]
            m[12] = t[0]; m[13] = t[1]; m[14] = t[2]; m[15] = 1f
            return m
        }

        fun visit(ni: Int, parent: FloatArray, depth: Int) {
            if (depth > 64 || ni !in nodes.indices) return
            val n = nodes[ni]
            val world = FloatArray(16)
            Mat4.mul(world, parent, nodeMatrix(n))
            (n["mesh"] as? Double)?.let { addMesh(it.toInt(), world) }
            (n["children"] as? List<Any?>)?.forEach { visit((it as Double).toInt(), world, depth + 1) }
        }

        val ident = FloatArray(16).also { Mat4.identity(it) }
        val scenes = root["scenes"] as? List<Map<String, Any?>>
        if (scenes != null && scenes.isNotEmpty()) {
            val sc = scenes[(root["scene"] as? Double)?.toInt() ?: 0]
            (sc["nodes"] as? List<Any?>)?.forEach { visit((it as Double).toInt(), ident, 0) }
        } else if (nodes.isNotEmpty()) {
            val children = HashSet<Int>()
            nodes.forEach { n -> (n["children"] as? List<Any?>)?.forEach { children.add((it as Double).toInt()) } }
            for (i in nodes.indices) if (i !in children) visit(i, ident, 0)
        } else {
            for (i in meshes.indices) addMesh(i, ident)
        }
        require(idx.n >= 3) { "GLB contains no triangle meshes" }
        return MeshData(verts.a.copyOf(verts.n), idx.a.copyOf(idx.n))
    }
}
