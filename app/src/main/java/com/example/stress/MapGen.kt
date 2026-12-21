package com.example.stress

import kotlin.math.*
import kotlin.random.Random

class FBuf {
    var a = FloatArray(4096); var n = 0
    // 12 floats per instance: x,y,z,angle | sx,sy,sz,0 | r,g,b,0
    fun put12(x: Float, y: Float, z: Float, ang: Float, sx: Float, sy: Float, sz: Float,
              r: Float, g: Float, b: Float) {
        if (n + 12 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = x; a[n++] = y; a[n++] = z; a[n++] = ang
        a[n++] = sx; a[n++] = sy; a[n++] = sz; a[n++] = 0f
        a[n++] = r; a[n++] = g; a[n++] = b; a[n++] = 0f
    }
    val count get() = n / 12
}

enum class MapType(val title: String, val top: FloatArray, val hor: FloatArray, val fogK: Float, val stars: Boolean = false) {
    CITY("City", floatArrayOf(.30f, .50f, .85f), floatArrayOf(.72f, .84f, .95f), .35f),
    ISLAND("Island", floatArrayOf(.28f, .55f, .90f), floatArrayOf(.75f, .87f, .95f), .30f),
    DUNGEON("Dungeon", floatArrayOf(.02f, .02f, .04f), floatArrayOf(.05f, .04f, .07f), .90f),
    LAKE("Lake", floatArrayOf(.30f, .52f, .88f), floatArrayOf(.74f, .85f, .93f), .30f),
    PORT("Port", floatArrayOf(.32f, .52f, .82f), floatArrayOf(.78f, .84f, .90f), .40f),
    MOUNTAINS("Mountains", floatArrayOf(.25f, .45f, .85f), floatArrayOf(.80f, .86f, .95f), .35f),
    FOREST("Forest", floatArrayOf(.35f, .55f, .75f), floatArrayOf(.70f, .80f, .72f), .60f),
    SPACE("Space", floatArrayOf(0f, 0f, .02f), floatArrayOf(0f, 0f, .04f), 0f, true),
    DESERT("Desert", floatArrayOf(.35f, .60f, .95f), floatArrayOf(.95f, .85f, .65f), .40f),
    PC("Inside PC", floatArrayOf(.01f, .03f, .05f), floatArrayOf(.04f, .09f, .12f), .50f)
}

// mesh slots: 0 circle, 1 square, 2 triangle, 3 box, 4 monkey, 5 teapot, 6 water, 7 sphere, 8 cylinder
object MapGen {
    private const val CIRCLE = 0; private const val SQUARE = 1; private const val TRI = 2
    private const val BOX = 3; private const val MONKEY = 4; private const val TEAPOT = 5
    private const val WATER = 6; private const val SPHERE = 7; private const val CYL = 8
    const val NTYPES = 9

    fun generate(type: MapType, budget: Int): Array<FBuf> {
        val b = Array(NTYPES) { FBuf() }
        val rnd = Random(7)
        when (type) {
            MapType.CITY -> city(b, rnd, budget)
            MapType.ISLAND -> island(b, rnd, budget)
            MapType.DUNGEON -> dungeon(b, rnd, budget)
            MapType.LAKE -> lake(b, rnd, budget)
            MapType.PORT -> port(b, rnd, budget)
            MapType.MOUNTAINS -> mountains(b, rnd, budget)
            MapType.FOREST -> forest(b, rnd, budget)
            MapType.SPACE -> space(b, rnd, budget)
            MapType.DESERT -> desert(b, rnd, budget)
            MapType.PC -> pc(b, rnd, budget)
        }
        return b
    }

    private fun noise(x: Float, z: Float) =
        sin(x * .05f) * cos(z * .04f) + .5f * sin(x * .13f + z * .09f) + .25f * sin(x * .31f - z * .27f)

    private fun city(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 2.5).toInt().coerceAtLeast(12)
        val half = s / 2f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            val road = gx % 6 == 0 || gz % 6 == 0
            val cross = gx % 6 == 0 && gz % 6 == 0
            if (road) {
                b[SQUARE].put12(x, 0f, z, 0f, 1f, 1f, 1f, .2f, .2f, .22f)
                if (cross) {
                    b[TRI].put12(x, .8f, z, 0f, .25f, 1.6f, .25f, 1f, .9f, .5f)
                    b[SPHERE].put12(x, 1.7f, z, 0f, .3f, .3f, .3f, 1f, .95f, .6f)
                    val r = rnd.nextFloat()
                    if (r < .02f) b[MONKEY].put12(x, .5f, z, rnd.nextFloat() * 6.28f, .9f, .9f, .9f, .8f, .7f, .3f)
                    else if (r < .035f) b[TEAPOT].put12(x, .5f, z, 0f, .9f, .9f, .9f, .9f, .9f, .9f)
                } else if (rnd.nextFloat() < .06f) {
                    val a = if (gx % 6 == 0) 1.57f else 0f
                    b[BOX].put12(x, .1f, z, a, .6f, .5f, 1.2f, rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat())
                }
            } else {
                val bx = gx / 6; val bz = gz / 6
                if ((bx + bz) % 7 == 3) {
                    b[CIRCLE].put12(x, .02f, z, 0f, 1f, 1f, 1f, .15f, .5f, .2f)
                    if (rnd.nextFloat() < .35f) b[TRI].put12(x, .6f, z, rnd.nextFloat() * 6.28f, .7f, 1.2f, .7f, .1f, .6f, .15f)
                    else if (rnd.nextFloat() < .3f) tree(b, x, .02f, z, .9f + rnd.nextFloat(), rnd)
                } else {
                    val dx = x / half; val dz = z / half
                    val d2 = dx * dx + dz * dz
                    val h = 1f + rnd.nextFloat() * 8f * exp(-d2 * 2f) + rnd.nextFloat() * 2f
                    val g = .4f + rnd.nextFloat() * .4f
                    b[BOX].put12(x, h * .5f, z, 0f, .9f, h / .6f, 2.2f, g, g, g + .1f)
                }
            }
        }
    }

    private fun island(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.3).toInt().coerceAtLeast(12)
        val half = s / 2f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            val edge = 1f - min(1f, sqrt(x * x + z * z) / half)
            val h = noise(gx.toFloat(), gz.toFloat()) * .6f + edge * 1.6f - .5f
            if (h < 0f) {
                b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .1f, .3f, .7f)
                continue
            }
            val height = 0.5f + h * 4f
            val (r, g, bl) = when {
                h < .15f -> Triple(.9f, .85f, .55f)
                h < 1.0f -> Triple(.2f, .6f, .2f)
                h < 1.6f -> Triple(.5f, .5f, .5f)
                else -> Triple(.95f, .95f, 1f)
            }
            b[BOX].put12(x, height * .5f, z, 0f, 1f, height / .6f, 2.5f, r, g, bl)
            val top = height
            val q = rnd.nextFloat()
            if (h >= .15f && h <= 1.0f && q < .15f) {
                if (q < .05f) tree(b, x, top, z, 1.2f + rnd.nextFloat(), rnd)
                else b[TRI].put12(x, top + .7f, z, rnd.nextFloat() * 6.28f, .7f, 1.4f, .7f, .05f, .4f + rnd.nextFloat() * .2f, .1f)
            } else if (h > 1.6f && q < .01f) {
                b[MONKEY].put12(x, top + .5f, z, rnd.nextFloat() * 6.28f, 1f, 1f, 1f, .6f, .4f, .2f)
            } else if (h < .15f && q < .01f) {
                b[TEAPOT].put12(x, top + .4f, z, rnd.nextFloat() * 6.28f, .8f, .8f, .8f, .9f, .9f, .9f)
            }
        }
    }

    private fun dungeon(b: Array<FBuf>, rnd: Random, budget: Int) {
        var s = sqrt(budget / 2.0).toInt().coerceAtLeast(15)
        if (s % 2 == 0) s++
        val wall = BooleanArray(s * s) { true }
        val stack = IntArray((s / 2 + 1) * (s / 2 + 1)); var sp = 0
        wall[1 * s + 1] = false; stack[sp++] = 1 * s + 1
        val dirs = intArrayOf(0, -2, 2, 0, 0, 2, -2, 0)
        while (sp > 0) {
            val cur = stack[sp - 1]; val cx = cur % s; val cy = cur / s
            val order = (0..3).shuffled(rnd); var moved = false
            for (d in order) {
                val nx = cx + dirs[d * 2]; val ny = cy + dirs[d * 2 + 1]
                if (nx in 1 until s - 1 && ny in 1 until s - 1 && wall[ny * s + nx]) {
                    wall[(cy + dirs[d * 2 + 1] / 2) * s + cx + dirs[d * 2] / 2] = false
                    wall[ny * s + nx] = false
                    stack[sp++] = ny * s + nx; moved = true; break
                }
            }
            if (!moved) sp--
        }
        // real dead ends: maze cells with exactly one open side
        val deadEnds = ArrayList<Int>()
        for (cy in 1 until s - 1 step 2) for (cx in 1 until s - 1 step 2) {
            var open = 0
            if (!wall[cy * s + cx - 1]) open++
            if (!wall[cy * s + cx + 1]) open++
            if (!wall[(cy - 1) * s + cx]) open++
            if (!wall[(cy + 1) * s + cx]) open++
            if (open == 1) deadEnds.add(cy * s + cx)
        }
        val half = s / 2f
        for (gy in 0 until s) for (gx in 0 until s) {
            val x = gx - half; val z = gy - half
            if (wall[gy * s + gx]) {
                val g = .3f + rnd.nextFloat() * .15f
                b[BOX].put12(x, 1.5f, z, 0f, 1f, 5f, 2.5f, g, g * .9f, g * .8f)
                if (rnd.nextFloat() < .02f) b[TRI].put12(x, 3.3f, z, 0f, .3f, .6f, .3f, 1f, .4f, .1f)
            } else {
                b[SQUARE].put12(x, 0f, z, 0f, 1f, 1f, 1f, .15f, .15f, .2f)
                val q = rnd.nextFloat()
                if (q < .05f) b[CIRCLE].put12(x, .05f, z, 0f, .3f, .3f, .3f, 1f, .85f, .1f)
                else if (q < .06f) b[MONKEY].put12(x, .4f, z, rnd.nextFloat() * 6.28f, .7f, .7f, .7f, .8f, .2f, .2f)
                else if (q < .075f) b[SPHERE].put12(x, 1.2f, z, 0f, .25f, .25f, .25f, 1f, .85f, .3f)
                else if (q < .09f) b[CYL].put12(x, 1.5f, z, 0f, .6f, 3f, .6f, .4f, .38f, .36f)
            }
        }
        for (c in deadEnds) b[TEAPOT].put12(c % s - half, .4f, c / s - half, 0f, .7f, .7f, .7f, 1f, .8f, .2f)
    }

    private fun lake(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.5).toInt().coerceAtLeast(20)
        val half = s / 2f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            val r = sqrt(x * x + z * z) / half
            val shape = r + noise(gx.toFloat(), gz.toFloat()) * .06f
            val islet = r < .07f
            when {
                islet -> {
                    b[BOX].put12(x, .4f, z, 0f, 1f, 1.3f, 2.5f, .3f, .55f, .25f)
                    if (abs(x) < .75f && abs(z) < .75f && gx == s / 2 && gz == s / 2) b[MONKEY].put12(x, 1.3f, z, 0f, 1.2f, 1.2f, 1.2f, .7f, .5f, .3f)
                    else if (rnd.nextFloat() < .1f) b[TEAPOT].put12(x, 1.1f, z, rnd.nextFloat() * 6.28f, .8f, .8f, .8f, .9f, .9f, .95f)
                }
                shape < .55f -> {
                    val deep = (.55f - shape) * 1.2f
                    b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .05f, .3f - deep * .1f, .5f - deep * .2f)
                }
                shape < .62f -> b[BOX].put12(x, .15f, z, 0f, 1f, .5f, 2.5f, .9f, .85f, .55f)
                else -> {
                    val h = .6f + (shape - .62f) * 6f * (.6f + noise(gx * 1.7f, gz * 1.7f).coerceIn(-.5f, 1f))
                    val rock = h > 2.2f
                    val col = if (rock) floatArrayOf(.5f, .5f, .52f) else floatArrayOf(.2f, .5f, .2f)
                    b[BOX].put12(x, h / 2f, z, 0f, 1f, h / .6f, 2.5f, col[0], col[1], col[2])
                    val q = rnd.nextFloat()
                    if (!rock && q < .22f) {
                        val th = 1.5f + rnd.nextFloat() * 2.5f
                        b[TRI].put12(x, h + th / 2f, z, rnd.nextFloat() * 6.28f, .9f, th, .9f, .05f, .3f + rnd.nextFloat() * .25f, .1f)
                        if (rnd.nextFloat() < .15f) b[SPHERE].put12(x + .4f, h + .3f, z, 0f, .6f, .6f, .6f, .15f, .45f, .15f)
                    } else if (!rock && shape < .75f && q < .235f) {
                        b[BOX].put12(x, h + .5f, z, 0f, 1f, 1.6f, 2.2f, .8f, .75f, .65f)
                        b[TRI].put12(x, h + 1.4f, z, 0f, 1.5f, .9f, 1f, .7f, .2f, .15f)
                    }
                }
            }
            if (gz == s / 2 && shape >= .5f && shape <= .62f && gx % 2 == 0)
                b[BOX].put12(x, .5f, z, 0f, 1f, .15f, 2f, .45f, .3f, .15f)
        }
    }

    private fun port(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.4).toInt().coerceAtLeast(30)
        val half = s / 2f
        val quay = half * .55f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            if (z < quay) {
                b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .05f, .35f, .5f)
            } else {
                b[BOX].put12(x, .25f, z, 0f, 1f, .83f, 2.5f, .45f, .45f, .48f)
                val q = rnd.nextFloat()
                if (z < quay + half * .25f && q < .35f) {
                    val st = 1 + rnd.nextInt(3)
                    for (k in 0 until st) b[BOX].put12(x, .5f + .6f * k + .3f, z, 0f, .9f, 1f, 2.2f,
                        rnd.nextFloat(), rnd.nextFloat() * .6f, rnd.nextFloat() * .6f)
                } else if (z > quay + half * .3f && gx % 7 == 3 && gz % 4 == 0) {
                    val h = 3f + rnd.nextFloat() * 3f
                    b[BOX].put12(x, .5f + h / 2f, z, 0f, 3f, h / .6f, 6f, .7f, .7f, .75f)
                } else if (gx % 15 == 0 && gz % 6 == 0 && q < .9f) {
                    b[BOX].put12(x, 5f, z, 0f, .3f, 14f, .3f, .9f, .6f, .1f)
                    b[BOX].put12(x, 10f, z + 2f, 0f, .3f, .4f, 12f, .9f, .6f, .1f)
                }
            }
        }
        var px = -half + 4
        while (px < half - 4) {
            var z = quay - 14
            while (z < quay) { b[BOX].put12(px, .45f, z, 0f, 1.6f, .4f, 2.5f, .45f, .3f, .15f); z += 1f }
            for (row in 0 until 2) {
                val zs = -half + 10 + row * 22
                if (zs < quay - 20 && rnd.nextFloat() < .8f) {
                    val sx = px + 4f
                    val c0 = rnd.nextFloat() * .6f + .3f; val c1 = rnd.nextFloat() * .5f; val c2 = rnd.nextFloat() * .5f
                    b[BOX].put12(sx, .8f, zs, 0f, 1.6f, 1.6f, 7f, c0, c1, c2)
                    b[TRI].put12(sx, 3.5f, zs, 1.57f, 3.5f, 3.5f, 1f, .95f, .95f, .9f)
                }
            }
            px += 8
        }
        b[BOX].put12(-half * .92f, 8f, quay + 3f, 0f, 2.5f, 25f, 6f, .95f, .95f, .95f)
        b[CIRCLE].put12(-half * .92f, 16.5f, quay + 3f, 0f, 3f, 3f, 3f, 1f, .9f, .4f)
        b[MONKEY].put12(-half * .85f, 1.3f, quay + 6f, 0f, 1.5f, 1.5f, 1.5f, .7f, .5f, .3f)
        b[TEAPOT].put12(-half * .85f + 4f, 1.2f, quay + 6f, 0f, 1.5f, 1.5f, 1.5f, .9f, .9f, .95f)
        // fuel tanks and bollards on the quay
        var tx = -half + 12f
        while (tx < half - 6f) { b[CYL].put12(tx, 3f, quay + half * .42f, 0f, 5f, 6f, 5f, .85f, .85f, .88f); tx += 14f }
        var bx = -half + 3f
        while (bx < half - 3f) { b[CYL].put12(bx, .7f, quay + .6f, 0f, .4f, .8f, .4f, .2f, .2f, .22f); bx += 2f }
    }

    private fun tree(b: Array<FBuf>, x: Float, y: Float, z: Float, h: Float, rnd: Random) {
        b[CYL].put12(x, y + h / 2f, z, 0f, .25f, h, .25f, .4f, .27f, .14f)
        val c = .9f + rnd.nextFloat() * .9f
        b[SPHERE].put12(x, y + h + c * .3f, z, 0f, c, c, c, .1f, .45f + rnd.nextFloat() * .25f, .12f)
    }

    private fun mountains(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.2).toInt().coerceAtLeast(30)
        val half = s / 2f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            val r = sqrt(x * x + z * z) / half
            val e = ((noise(gx.toFloat(), gz.toFloat()) + 1.75f) / 3.5f).coerceIn(0f, 1f) *
                (1.15f - r * r * .7f).coerceAtLeast(.1f)
            val h = e * e * 45f
            if (h < 1.2f) { b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .1f, .3f, .55f); continue }
            val (cr, cg, cb) = when {
                h < 6f -> Triple(.25f, .5f, .2f)
                h < 16f -> Triple(.45f, .38f, .3f)
                h < 28f -> Triple(.5f, .5f, .52f)
                else -> Triple(.95f, .95f, 1f)
            }
            b[BOX].put12(x, h / 2f, z, 0f, 1f, h / .6f, 2.5f, cr, cg, cb)
            val q = rnd.nextFloat()
            if (h < 8f && q < .12f) tree(b, x, h, z, 1f + rnd.nextFloat() * 1.5f, rnd)
            else if (h in 14f..30f && q < .004f) b[MONKEY].put12(x, h + .5f, z, rnd.nextFloat() * 6.28f, 1.2f, 1.2f, 1.2f, .45f, .42f, .4f)
            else if (h > 8f && h < 28f && q < .02f) b[SPHERE].put12(x, h + .3f, z, 0f, .8f, .6f, .8f, .5f, .5f, .5f)
        }
    }

    private fun forest(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.8).toInt().coerceAtLeast(30)
        val half = s / 2f
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            if (abs(z - 10f * sin(x * .06f)) < 2.5f) { b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .1f, .35f, .5f); continue }
            val hg = .5f + (noise(gx.toFloat(), gz.toFloat()) + 1.75f) * .35f
            b[BOX].put12(x, hg / 2f, z, 0f, 1f, hg / .6f, 2.5f, .15f + rnd.nextFloat() * .1f, .4f + rnd.nextFloat() * .2f, .12f)
            val q = rnd.nextFloat()
            when {
                q < .30f -> {
                    val th = 1.2f + rnd.nextFloat() * 1.8f
                    b[CYL].put12(x, hg + th / 2f, z, 0f, .3f, th, .3f, .35f, .24f, .12f)
                    if (rnd.nextFloat() < .5f) {
                        val c = 1.4f + rnd.nextFloat() * .9f
                        b[SPHERE].put12(x, hg + th + c * .3f, z, 0f, c, c, c, .08f, .4f + rnd.nextFloat() * .25f, .1f)
                    } else {
                        b[TRI].put12(x, hg + th + 1.2f, z, rnd.nextFloat() * 6.28f, 1.6f, 2.8f, 1.6f, .05f, .33f + rnd.nextFloat() * .15f, .1f)
                    }
                }
                q < .33f -> {
                    b[CYL].put12(x, hg + .15f, z, 0f, .12f, .3f, .12f, .9f, .9f, .8f)
                    b[SPHERE].put12(x, hg + .35f, z, 0f, .35f, .25f, .35f, .85f, .1f, .1f)
                }
                q < .345f -> b[SPHERE].put12(x, hg + .2f, z, 0f, .9f, .6f, .9f, .5f, .5f, .52f)
                q < .347f -> b[MONKEY].put12(x, hg + .4f, z, rnd.nextFloat() * 6.28f, .8f, .8f, .8f, .5f, .35f, .2f)
                q < .348f -> b[TEAPOT].put12(x, hg + .4f, z, 0f, .8f, .8f, .8f, .9f, .9f, .95f)
            }
        }
    }

    private fun space(b: Array<FBuf>, rnd: Random, budget: Int) {
        val rr = (sqrt(budget.toFloat()) * .35f).coerceAtLeast(30f)
        val n = (budget * .7f).toInt()
        for (i in 0 until n) {
            val ang = rnd.nextFloat() * 6.2832f
            val rad = rr * (.25f + .75f * sqrt(rnd.nextFloat()))
            val y = (rnd.nextFloat() - .5f) * rr * .12f
            val size = .3f + rnd.nextFloat().pow(3) * 2.5f
            val g = .35f + rnd.nextFloat() * .3f
            val q = rnd.nextFloat()
            val px = cos(ang) * rad; val pz = sin(ang) * rad
            when {
                q < .01f -> b[TEAPOT].put12(px, y, pz, rnd.nextFloat() * 6.28f, size, size, size, .8f, .8f, .85f)
                q < .015f -> b[MONKEY].put12(px, y, pz, rnd.nextFloat() * 6.28f, size, size, size, .7f, .6f, .4f)
                q < .04f -> b[BOX].put12(px, y, pz, rnd.nextFloat() * 6.28f, size * .8f, size * 1.3f, size * 2f, .7f, .7f, .75f)
                else -> b[SPHERE].put12(px, y, pz, rnd.nextFloat() * 6.28f,
                    size * (.7f + rnd.nextFloat() * .6f), size * (.6f + rnd.nextFloat() * .5f), size * (.7f + rnd.nextFloat() * .6f),
                    g, g * .9f, g * .8f)
            }
        }
        // planets, one with a ring
        val cols = arrayOf(floatArrayOf(.8f, .4f, .2f), floatArrayOf(.3f, .5f, .9f), floatArrayOf(.9f, .8f, .5f), floatArrayOf(.5f, .8f, .5f), floatArrayOf(.7f, .3f, .6f))
        for (k in cols.indices) {
            val ang = k * 1.26f + .4f; val rad = rr * (.3f + k * .13f); val sz = rr * (.05f + rnd.nextFloat() * .06f)
            val px = cos(ang) * rad; val pz = sin(ang) * rad
            b[SPHERE].put12(px, 0f, pz, 0f, sz, sz, sz, cols[k][0], cols[k][1], cols[k][2])
            if (k == 2) b[CIRCLE].put12(px, 0f, pz, 0f, sz * 2.4f, sz * 2.4f, 1f, .75f, .65f, .45f)
        }
        // sun and a small station in the middle
        b[SPHERE].put12(.5f * rr * 1.3f, .7f * rr * 1.3f, .4f * rr * 1.3f, 0f, rr * .12f, rr * .12f, rr * .12f, 1f, .9f, .5f)
        b[CYL].put12(0f, 0f, 0f, 0f, 2f, rr * .08f, 2f, .85f, .85f, .9f)
        b[BOX].put12(rr * .04f, 0f, 0f, 0f, rr * .05f, .2f, rr * .05f / .4f * .6f, .2f, .3f, .8f)
        b[BOX].put12(-rr * .04f, 0f, 0f, 0f, rr * .05f, .2f, rr * .05f / .4f * .6f, .2f, .3f, .8f)
    }

    private fun desert(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 1.2).toInt().coerceAtLeast(30)
        val half = s / 2f
        val ox = half * .4f; val oz = -half * .3f; val oR = max(4f, half * .08f)
        for (gx in 0 until s) for (gz in 0 until s) {
            val x = gx - half; val z = gz - half
            val d = sqrt((x - ox) * (x - ox) + (z - oz) * (z - oz))
            if (d < oR) { b[WATER].put12(x, .3f, z, 0f, 1f, 1f, 1f, .1f, .45f, .55f); continue }
            val dune = sin(x * .07f) * cos(z * .05f) * 2f + sin(x * .021f + z * .043f) * 3f
            val h = (2f + dune * .6f + noise(gx.toFloat(), gz.toFloat()) * .8f).coerceAtLeast(.5f)
            val sh = rnd.nextFloat() * .06f
            b[BOX].put12(x, h / 2f, z, 0f, 1f, h / .6f, 2.5f, .85f + sh, .72f + sh, .45f + sh)
            val q = rnd.nextFloat()
            if (d < oR * 1.6f && q < .2f) {
                val th = 2f + rnd.nextFloat() * 2f
                b[CYL].put12(x, h + th / 2f, z, 0f, .3f, th, .3f, .45f, .32f, .16f)
                b[SPHERE].put12(x, h + th + .3f, z, 0f, 1.6f, .8f, 1.6f, .1f, .5f, .15f)
            } else if (q < .006f) {
                b[CYL].put12(x, h + 1f, z, 0f, .5f, 2f, .5f, .15f, .5f, .2f)
                b[CYL].put12(x + .5f, h + 1.3f, z, 0f, .3f, .8f, .3f, .15f, .5f, .2f)
            } else if (q < .012f) b[SPHERE].put12(x, h + .3f, z, 0f, 1f, .7f, 1f, .55f, .45f, .35f)
            else if (q < .0125f) b[MONKEY].put12(x, h + .4f, z, rnd.nextFloat() * 6.28f, .7f, .7f, .7f, .95f, .93f, .85f)
            else if (q < .013f) b[TEAPOT].put12(x, h + .4f, z, 0f, .7f, .7f, .7f, .8f, .6f, .2f)
        }
        // stepped pyramid
        val px = -half * .5f; val pz = half * .4f
        for (k in 0 until 14) {
            val w = 28f - 2f * k
            b[BOX].put12(px, 3f + .5f + k, pz, 0f, w, 1f / .6f, w / .4f, .88f - k * .01f, .74f - k * .01f, .42f)
        }
    }

    /**
     * ATX motherboard seen from the component side. u runs -1..1 from the rear I/O edge to the front,
     * v runs -1..1 from the top edge to the bottom edge.
     */
    private fun pc(b: Array<FBuf>, rnd: Random, budget: Int) {
        val s = sqrt(budget / 2.2).toInt().coerceAtLeast(24)
        val d = s / 2f          // half depth of the board
        val w = d * .8f         // half width (ATX is 244 x 305 mm)
        fun x(u: Float) = u * w
        fun z(v: Float) = v * d
        // areas taken by components: u0, v0, u1, v1
        val used = ArrayList<FloatArray>()
        fun reserve(u0: Float, v0: Float, u1: Float, v1: Float) { used.add(floatArrayOf(u0, v0, u1, v1)) }

        /** A box given by board position, bottom height and real dimensions (heights in units of d). */
        fun box(u: Float, v: Float, y: Float, sw: Float, sh: Float, sd: Float, r: Float, g: Float, bl: Float) {
            b[BOX].put12(x(u), (y + sh * .5f) * d, z(v), 0f, sw * d, sh * d / .6f, sd * d / .4f, r, g, bl)
        }
        fun cyl(u: Float, v: Float, y: Float, dia: Float, h: Float, r: Float, g: Float, bl: Float) {
            b[CYL].put12(x(u), (y + h * .5f) * d, z(v), 0f, dia * d, h * d, dia * d, r, g, bl)
        }
        /** Upright disc facing +v: a flattened sphere. */
        fun fan(u: Float, v: Float, y: Float, dia: Float) {
            b[SPHERE].put12(x(u), y * d, z(v), 0f, dia * d, dia * d, .025f * d, .05f, .05f, .06f)
            b[SPHERE].put12(x(u), y * d, z(v) + .014f * d, 0f, dia * .34f * d, dia * .34f * d, .03f * d, .25f, .55f, .9f)
        }

        b[SQUARE].put12(0f, 0f, 0f, 0f, 2f * w + 2f, 2f * d + 2f, 1f, .05f, .25f, .12f)

        // screw holes
        for (u in floatArrayOf(-.93f, 0f, .93f)) for (v in floatArrayOf(-.93f, -.03f, .93f)) {
            b[CIRCLE].put12(x(u), .02f, z(v), 0f, .06f * d, .06f * d, 1f, .75f, .65f, .3f)
            reserve(u - .05f, v - .04f, u + .05f, v + .04f)
        }

        // rear I/O: shroud with ports along the left edge
        box(-.86f, -.55f, 0f, .14f, .16f, .66f, .12f, .12f, .14f)
        for (i in 0 until 6) box(-.96f, -.82f + i * .1f, 0f, .08f, .11f, .065f, .7f, .7f, .74f)
        reserve(-1f, -.9f, -.74f, -.2f)

        // CPU socket, heat spreader and tower cooler
        val cu = -.22f; val cv = -.52f
        box(cu, cv, 0f, .36f, .025f, .36f, .72f, .72f, .75f)
        box(cu, cv, .025f, .24f, .03f, .24f, .5f, .5f, .53f)
        for (i in -1..1 step 2) for (k in -1..1 step 2) cyl(cu + i * .08f, cv + k * .04f, .05f, .03f, .46f, .8f, .45f, .2f)
        for (i in 0 until 16) box(cu, cv, .11f + i * .024f, .42f, .008f, .2f, .75f, .76f, .8f)
        box(cu, cv, .49f, .42f, .02f, .2f, .12f, .12f, .14f)
        fan(cu, cv + .17f, .3f, .34f)
        reserve(cu - .28f, cv - .22f, cu + .28f, cv + .22f)

        // VRM heat sinks above and left of the socket, chokes and capacitors beside them
        box(cu, -.86f, 0f, .42f, .09f, .09f, .2f, .2f, .23f)
        box(-.62f, -.55f, 0f, .09f, .09f, .42f, .2f, .2f, .23f)
        for (i in 0 until 6) {
            box(cu - .18f + i * .072f, -.78f, 0f, .045f, .045f, .045f, .3f, .3f, .32f)
            box(-.54f, -.7f + i * .065f, 0f, .045f, .045f, .045f, .3f, .3f, .32f)
        }
        for (i in 0 until 7) cyl(cu - .21f + i * .07f, -.73f, 0f, .035f, .06f, .75f, .75f, .8f)
        reserve(cu - .28f, -.93f, cu + .28f, -.7f); reserve(-.69f, -.79f, -.5f, -.32f)

        // 8-pin CPU power, top left
        box(-.64f, -.92f, 0f, .14f, .07f, .06f, .9f, .9f, .86f)
        reserve(-.74f, -.98f, -.54f, -.86f)

        // four DIMM slots right of the CPU; modules in the 2nd and 4th
        for (k in 0 until 4) {
            val u = .26f + k * .11f
            box(u, -.46f, 0f, .045f, .025f, .9f, if (k % 2 == 1) .2f else .08f, .08f, .1f)
            box(u, -.91f, 0f, .06f, .06f, .025f, .8f, .8f, .82f)   // latches
            box(u, -.01f, 0f, .06f, .06f, .025f, .8f, .8f, .82f)
            if (k % 2 == 1) {
                box(u, -.46f, .025f, .018f, .2f, .85f, .08f, .3f, .14f)
                box(u, -.46f, .025f, .022f, .025f, .82f, .85f, .68f, .25f)   // gold contacts
                for (c in 0 until 8) box(u, -.82f + c * .103f, .085f, .034f, .09f, .07f, .05f, .05f, .06f)
                box(u, -.46f, .22f, .03f, .025f, .85f, .2f, .55f, .9f)
            }
        }
        reserve(.21f, -.95f, .64f, .03f)

        // 24-pin power on the front edge
        box(.89f, -.4f, 0f, .075f, .08f, .34f, .9f, .9f, .86f)
        reserve(.82f, -.63f, .98f, -.17f)

        // M.2 SSD between the CPU and the graphics card
        box(cu, -.14f, 0f, .5f, .02f, .11f, .08f, .2f, .5f)
        box(cu - .1f, -.14f, .02f, .12f, .025f, .08f, .05f, .05f, .06f)
        box(cu + .09f, -.14f, .02f, .15f, .025f, .08f, .05f, .05f, .06f)
        reserve(cu - .34f, -.22f, cu + .34f, -.06f)

        // PCIe slots: long x16, two short x1, second x16
        box(-.3f, .13f, 0f, .74f, .04f, .05f, .07f, .07f, .08f)
        box(-.55f, .47f, 0f, .24f, .04f, .045f, .07f, .07f, .08f)
        box(-.55f, .62f, 0f, .24f, .04f, .045f, .07f, .07f, .08f)
        box(-.3f, .79f, 0f, .74f, .04f, .05f, .07f, .07f, .08f)
        reserve(-.8f, .43f, -.37f, .66f); reserve(-.8f, .74f, .18f, .84f)

        // graphics card standing in the first x16 slot, fans facing the bottom edge
        box(-.21f, .13f, .04f, 1.1f, .03f, .02f, .85f, .68f, .25f)          // edge connector
        box(-.21f, .13f, .07f, 1.26f, .42f, .012f, .06f, .2f, .12f)         // PCB
        box(-.21f, .18f, .08f, 1.24f, .4f, .085f, .13f, .13f, .15f)         // cooler
        box(-.21f, .18f, .48f, 1.24f, .018f, .087f, .35f, .85f, .2f)        // light strip
        box(-.93f, .15f, 0f, .015f, .52f, .15f, .7f, .7f, .74f)             // bracket
        for (i in 0 until 3) fan(-.62f + i * .41f, .233f, .28f, .35f)
        reserve(-1f, .06f, .46f, .3f)

        // chipset heat sink
        box(.5f, .5f, 0f, .3f, .05f, .3f, .25f, .25f, .28f)
        for (i in 0 until 6) box(.5f, .39f + i * .044f, .05f, .26f, .025f, .016f, .5f, .5f, .55f)
        reserve(.31f, .34f, .69f, .66f)

        // SATA ports, CMOS battery, BIOS chip, front panel headers
        for (i in 0 until 4) box(.91f, .3f + i * .11f, 0f, .09f, .07f, .085f, .1f, .1f, .12f)
        reserve(.84f, .24f, .98f, .69f)
        cyl(.02f, .55f, 0f, .14f, .02f, .8f, .8f, .83f)
        box(.2f, .68f, 0f, .08f, .025f, .08f, .05f, .05f, .06f)
        reserve(-.08f, .48f, .28f, .74f)
        for (i in 0 until 12) box(.3f + i * .05f, .92f, 0f, .018f, .045f, .018f, .9f, .75f, .25f)
        reserve(.26f, .88f, .9f, .96f)
        b[MONKEY].put12(x(-.82f), .05f * d, z(.91f), 0f, .12f * d, .12f * d, .12f * d, .6f, .6f, .65f)
        reserve(-.9f, .86f, -.74f, .97f)

        // small parts fill only the free board area
        val caps = arrayOf(floatArrayOf(.1f, .2f, .7f), floatArrayOf(.15f, .15f, .16f), floatArrayOf(.75f, .75f, .8f))
        for (gx in 0 until s) for (gz in 0 until s) {
            val px = gx - s / 2f + .5f; val pz = gz - d + .5f
            if (abs(px) > w) continue
            val u = px / w; val v = pz / d
            val q = rnd.nextFloat()
            // copper traces lie flat, so they may pass under components
            if (q < .2f) {
                val rot = if ((gx / 6 + gz / 6) % 2 == 0) 0f else 1.5708f
                b[BOX].put12(px, .02f, pz, rot, 1f, .04f / .6f, .16f / .4f, .12f, .45f, .22f)
            }
            if (used.any { u > it[0] && v > it[1] && u < it[2] && v < it[3] }) continue
            if (gx % 3 == 1 && gz % 3 == 1 && q > .7f) {
                val c = caps[rnd.nextInt(3)]
                b[CYL].put12(px, .35f, pz, 0f, .55f, .7f, .55f, c[0], c[1], c[2])
            } else if (q > .9f) {
                b[BOX].put12(px, .1f, pz, 0f, .55f, .18f / .6f, .3f / .4f, .06f, .06f, .07f)
            } else if (q > .8f) {
                b[BOX].put12(px, .07f, pz, 0f, .35f, .12f / .6f, .18f / .4f, .7f, .55f, .3f)
            }
        }
    }
}
