package com.canon.multicampro.ui

import kotlin.math.floor
import kotlin.math.roundToInt

internal class CubeLut private constructor(val size: Int, private val values: FloatArray, private val low: FloatArray, private val high: FloatArray) {
    fun color(r: Int, g: Int, b: Int): Int {
        val x = coord(r, 0); val y = coord(g, 1); val z = coord(b, 2)
        val ix = floor(x).toInt(); val iy = floor(y).toInt(); val iz = floor(z).toInt()
        val jx = (ix + 1).coerceAtMost(size - 1); val jy = (iy + 1).coerceAtMost(size - 1); val jz = (iz + 1).coerceAtMost(size - 1)
        val dx = x - ix; val dy = y - iy; val dz = z - iz
        fun channel(c: Int): Int {
            fun at(a: Int, b: Int, d: Int) = values[((d * size + b) * size + a) * 3 + c]
            fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
            val a = mix(mix(at(ix,iy,iz),at(jx,iy,iz),dx),mix(at(ix,jy,iz),at(jx,jy,iz),dx),dy)
            val d = mix(mix(at(ix,iy,jz),at(jx,iy,jz),dx),mix(at(ix,jy,jz),at(jx,jy,jz),dx),dy)
            return (mix(a,d,dz).coerceIn(0f,1f)*255).roundToInt()
        }
        return (0xff shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }
    private fun coord(v: Int, c: Int) = ((v / 255f - low[c]) / (high[c] - low[c])).coerceIn(0f,1f) * (size - 1)
    companion object {
        fun parse(text: String): CubeLut {
            require(text.length <= 4_000_000) { "LUT too large" }
            var size = 0; var lo = floatArrayOf(0f,0f,0f); var hi = floatArrayOf(1f,1f,1f)
            val data = ArrayList<Float>()
            fun triple(p: List<String>): FloatArray {
                require(p.size == 3) { "Expected RGB triple" }
                return p.map { it.toFloat().also { n -> require(n.isFinite()) } }.toFloatArray()
            }
            text.lineSequence().forEach { raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isNotEmpty()) {
                    val p = line.split(Regex("\\s+"))
                    when (p[0]) {
                        "TITLE" -> Unit
                        "LUT_3D_SIZE" -> { require(size == 0 && p.size == 2); size = p[1].toInt(); require(size in 2..33) }
                        "DOMAIN_MIN" -> lo = triple(p.drop(1))
                        "DOMAIN_MAX" -> hi = triple(p.drop(1))
                        else -> { require(size > 0 && data.size < size*size*size*3) { "Only 3D CUBE LUTs (2–33) supported" }; data.addAll(triple(p).toList()) }
                    }
                }
            }
            require(size > 0 && data.size == size*size*size*3 && (0..2).all { hi[it] > lo[it] }) { "Invalid 3D LUT" }
            return CubeLut(size,data.toFloatArray(),lo,hi)
        }
    }
}
internal enum class FrameGuide(val label: String, val ratio: Float?) {
    OFF("OFF", null), WIDE("16:9",16f/9), CINEMA("2.39:1",2.39f), VERTICAL("9:16",9f/16), SQUARE("1:1",1f), SOCIAL("4:5",4f/5), CLASSIC("4:3",4f/3)
}
internal data class MonitorOptions(val lut: CubeLut? = null, val lutName: String = "OFF", val falseColor: Boolean = false, val zebra: Int = 0, val guide: FrameGuide = FrameGuide.OFF, val grid: Boolean = false)
internal object MonitorMath {
    fun luma(pixel: Int): Int = (54*((pixel shr 16) and 255)+183*((pixel shr 8) and 255)+19*(pixel and 255)) shr 8
    fun falseColor(y: Int): Int = when {
        y < 13 -> 0xff7020bd.toInt(); y < 26 -> 0xff2459ff.toInt(); y < 102 -> 0xff777777.toInt()
        y < 140 -> 0xff2ca65d.toInt(); y < 180 -> 0xffff83b6.toInt(); y < 230 -> 0xffb5b5b5.toInt()
        y < 242 -> 0xffffdf00.toInt(); else -> 0xffff3030.toInt()
    }
    fun transform(p: Int, x: Int, y: Int, options: MonitorOptions): Int {
        val level = luma(p)
        val base = if (options.falseColor) falseColor(level) else options.lut?.color((p shr 16) and 255,(p shr 8) and 255,p and 255) ?: p
        return if (options.zebra > 0 && level*100 >= options.zebra*255 && (x+y)%12 < 5) 0xffffffff.toInt() else base
    }
    fun guideSize(w: Float,h: Float,ratio: Float): Pair<Float,Float> = if(w/h > ratio) h*ratio to h else w to w/ratio
}
