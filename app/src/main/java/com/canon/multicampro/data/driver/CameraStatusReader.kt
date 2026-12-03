package com.canon.multicampro.data.driver

import com.canon.multicampro.domain.model.CameraTelemetry
import java.util.Locale
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class CameraStatus(val battery: String?, val freeBytes: Long?)

/** Standard PTP data sets; read only. No guesses for unsupported values or cards. */
internal object CameraStatusReader {
    private fun le(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun battery(bytes: ByteArray?): String? = bytes?.takeIf { it.size == 1 }
        ?.let { (it[0].toInt() and 255).takeIf { n -> n <= 100 }?.let { n -> "$n%" } }
    fun storageIds(bytes: ByteArray?): List<Int>? {
        if (bytes == null || bytes.size < 4) return null
        val b = le(bytes); val count = b.int
        if (count !in 0..16 || b.remaining() != count * 4) return null
        return List(count) { b.int }.distinct().filter { it and 0xffff != 0 }
    }
    fun freeBytes(bytes: ByteArray?): Long? {
        if (bytes == null || bytes.size < 26) return null
        val b = le(bytes); val max = b.getLong(6); val free = b.getLong(14)
        return free.takeIf { it >= 0 && (max == -1L || max >= it) }
    }
    fun read(request: (Int, IntArray) -> ByteArray?): CameraStatus {
        val battery = battery(request(0x1015, intArrayOf(0x5001)))
        val ids = storageIds(request(0x1004, intArrayOf())).takeUnless { it.isNullOrEmpty() }
            ?: storageIds(request(0x9101, intArrayOf()))
        var total: Long? = if (ids.isNullOrEmpty()) null else 0L
        for (id in ids.orEmpty()) {
            val free = freeBytes(request(0x1005, intArrayOf(id)))
                ?: freeBytes(request(0x9102, intArrayOf(id)))
            total = if (total == null || free == null || Long.MAX_VALUE - total < free) null else total + free
        }
        return CameraStatus(battery, total)
    }
}

/** Canon EOS event and property identifiers cross-checked with libgphoto2 2.5.31 ptp.h/config.c.
 * Only decode known scalar properties. Unknown battery codes are not percentages.
 */
internal object EosControls {
    private val iso = mapOf(0x00 to "Auto", 0x01 to "Auto", 0x40 to "50", 0x43 to "64", 0x45 to "80", 0x48 to "100", 0x4b to "125", 0x4d to "160", 0x50 to "200", 0x53 to "250", 0x55 to "320", 0x58 to "400", 0x5b to "500", 0x5d to "640", 0x60 to "800", 0x63 to "1000", 0x65 to "1250", 0x68 to "1600", 0x6b to "2000", 0x6d to "2500", 0x70 to "3200", 0x73 to "4000", 0x75 to "5000", 0x78 to "6400", 0x7b to "8000", 0x7d to "10000", 0x80 to "12800", 0x83 to "16000", 0x85 to "20000", 0x88 to "25600", 0x90 to "51200", 0x98 to "102400")
    private val tv = mapOf(0x5d to "1/25", 0x60 to "1/30", 0x63 to "1/40", 0x65 to "1/50", 0x68 to "1/60", 0x6b to "1/80", 0x6d to "1/100", 0x70 to "1/125", 0x73 to "1/160", 0x75 to "1/200", 0x78 to "1/250", 0x7b to "1/320", 0x7d to "1/400", 0x80 to "1/500", 0x83 to "1/640", 0x85 to "1/800", 0x88 to "1/1000", 0x90 to "1/2000", 0x98 to "1/4000", 0xa0 to "1/8000", 0x58 to "1/15", 0x5b to "1/20", 0x50 to "1/8")
    private val av = mapOf(0x10 to "1.4", 0x13 to "1.6", 0x15 to "1.8", 0x18 to "2", 0x1b to "2.2", 0x1d to "2.5", 0x20 to "2.8", 0x23 to "3.2", 0x25 to "3.5", 0x28 to "4", 0x2b to "4.5", 0x2d to "5", 0x30 to "5.6", 0x33 to "6.3", 0x35 to "7.1", 0x38 to "8", 0x3b to "9", 0x3d to "10", 0x40 to "11", 0x43 to "13", 0x45 to "14", 0x48 to "16", 0x50 to "22")
    private val wb = mapOf(0 to "Auto", 1 to "Daylight", 2 to "Cloudy", 3 to "Tungsten", 4 to "Fluorescent", 5 to "Flash", 6 to "Manual", 8 to "Shadow", 9 to "Kelvin", 23 to "AWB White")
    private val watched = setOf(0xD101,0xD102,0xD103,0xD109,0xD10A,0xD111)
    fun eventValues(payload: ByteArray): Map<Int,Int> {
        val b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val values = mutableMapOf<Int,Int>()
        var pos = 0
        while (payload.size-pos >= 8) {
            val size=b.getInt(pos); val type=b.getInt(pos+4)
            if(size<8 || size>payload.size-pos) break
            if(type==0xc189 && size>=13) {
                val id=b.getInt(pos+8)
                if(id in watched && size>=14) values[id]=b.getShort(pos+12).toInt() and 0xffff
                else if(id==0xD109) values[id]=b.get(pos+12).toInt() and 0xff
            }
            pos+=size
        }
        return values
    }
    fun battery(code:Int?): String? = when(code) {0->"Low";1->"~50%";2->"~100%";4->"~75%";5->"~25%";else->null}
    fun update(t:CameraTelemetry, values:Map<Int,Int>):CameraTelemetry {
        fun label(id:Int, table:Map<Int,String>, old:String, prefix:String=""):String {
            val raw=values[id] ?: return old
            return table[raw]?.let { prefix+it } ?: "0x${raw.toString(16)}"
        }
        val mode=values[0xD109]
        val kelvin=values[0xD10A]?.takeIf{it in 2500..10000}
        val white=when {
            mode==9 -> kelvin?.let{"${it}K"} ?: "Kelvin"
            mode!=null -> wb[mode] ?: "0x${mode.toString(16)}"
            kelvin!=null && (t.whiteBalance=="Kelvin" || t.whiteBalance.endsWith("K")) -> "${kelvin}K"
            else -> t.whiteBalance
        }
        return t.copy(iso=label(0xD103,iso,t.iso),shutterSpeed=label(0xD102,tv,t.shutterSpeed),
            aperture=label(0xD101,av,t.aperture,"f/"),whiteBalance=white,
            batteryLevel=battery(values[0xD111]) ?: t.batteryLevel)
    }
    fun encode(key:String, input:String):Pair<Int,Int> {
        val k=key.lowercase(Locale.ROOT); val v=input.trim()
        val id=when(k){"iso"->0xD103;"tv","shutter"->0xD102;"av","aperture"->0xD101;"wb"->0xD10A;else->error("Unsupported exposure property")}
        val raw=if(v.startsWith("0x",true)) v.drop(2).toIntOrNull(16) else when(id){
            0xD10A->v.uppercase(Locale.ROOT).removeSuffix("K").trim().toIntOrNull()?.takeIf{it in 2500..10000 && it%100==0}
            else-> (when(id){0xD103->iso;0xD102->tv;else->av}).entries.firstOrNull{it.value.equals(v.removePrefix("f/"),true)}?.key
        }
        require(raw!=null && raw in 0..65535 && (id!=0xD10A || raw in 2500..10000)) { "Unsupported value: $input" }
        return id to raw
    }
}
