package com.rabbitc.subway.data.json

import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.IOException

/**
 * 兼容 {@code "geometry"} 的两种写法：
 *
 * <ul>
 *   <li>老口径：{@code "geometry": "polyline"}（字符串，只表示折线模式）；</li>
 *   <li>新口径：{@code "geometry": { tracks, spans, polyline }}（线级轨道图）。</li>
 * </ul>
 *
 * <p>用字段级 {@code @JsonAdapter} 而不是换字段名，是为了让还没生成轨道数据的
 * 城市（广州东环城际等仍是字符串）继续正常解析。
 */
class LineGeometryAdapter : TypeAdapter<LineGeometry>() {

    /**
     * 读取。
     *
     * @param `in` 在 参数
     * @return LineGeometry 实例
     */
    @Throws(IOException::class)
    override fun read(`in`: JsonReader): LineGeometry? {
        val token = `in`.peek()
        if (token == JsonToken.NULL) {
            `in`.nextNull()
            return null
        }
        if (token == JsonToken.STRING) {
            val s = `in`.nextString()
            if ("polyline" == s) {
                val g = LineGeometry()
                g.polyline = true
                return g
            }
            return null
        }
        val g = LineGeometry()
        `in`.beginObject()
        while (`in`.hasNext()) {
            val name = `in`.nextName()
            when (name) {
                "polyline" -> g.polyline = `in`.nextBoolean()
                "tracks" -> g.tracks = readTracks(`in`)
                "spans" -> g.spans = readSpans(`in`)
                else -> `in`.skipValue()
            }
        }
        `in`.endObject()
        return g
    }

    @Throws(IOException::class)
    private fun readTracks(`in`: JsonReader): Array<LineGeometry.Track> {
        val out = ArrayList<LineGeometry.Track>()
        `in`.beginArray()
        while (`in`.hasNext()) {
            val t = LineGeometry.Track()
            `in`.beginObject()
            while (`in`.hasNext()) {
                val name = `in`.nextName()
                when (name) {
                    "id" -> t.id = `in`.nextString()
                    "length_km" -> t.lengthKm = `in`.nextDouble()
                    "path" -> t.path = readPath(`in`)
                    else -> `in`.skipValue()
                }
            }
            `in`.endObject()
            out.add(t)
        }
        `in`.endArray()
        return out.toTypedArray()
    }

    @Throws(IOException::class)
    private fun readPath(`in`: JsonReader): Array<DoubleArray> {
        val pts = ArrayList<DoubleArray>()
        `in`.beginArray()
        while (`in`.hasNext()) {
            `in`.beginArray()
            val lon = `in`.nextDouble()
            val lat = `in`.nextDouble()
            // 万一有第三个元素（高程）也读掉，避免读指针错位
            while (`in`.hasNext()) {
                `in`.nextDouble()
            }
            `in`.endArray()
            pts.add(doubleArrayOf(lon, lat))
        }
        `in`.endArray()
        return pts.toTypedArray()
    }

    @Throws(IOException::class)
    private fun readSpans(`in`: JsonReader): Array<LineGeometry.Span> {
        val out = ArrayList<LineGeometry.Span>()
        `in`.beginArray()
        while (`in`.hasNext()) {
            val s = LineGeometry.Span()
            `in`.beginObject()
            while (`in`.hasNext()) {
                val name = `in`.nextName()
                when (name) {
                    "track" -> s.track = `in`.nextString()
                    "from" -> s.from = `in`.nextString()
                    "to" -> s.to = `in`.nextString()
                    "from_km" -> s.fromKm = `in`.nextDouble()
                    "to_km" -> s.toKm = `in`.nextDouble()
                    else -> `in`.skipValue()
                }
            }
            `in`.endObject()
            out.add(s)
        }
        `in`.endArray()
        return out.toTypedArray()
    }

    /**
     * 写入数据。
     *
     * @param out out 参数
     * @param g g 参数
     */
    @Throws(IOException::class)
    override fun write(out: JsonWriter, g: LineGeometry?) {
        if (g == null) {
            out.nullValue()
            return
        }
        out.beginObject()
        if (g.polyline) {
            out.name("polyline").value(true)
        }
        g.tracks?.let { tracks ->
            out.name("tracks").beginArray()
            for (t in tracks) {
                out.beginObject()
                out.name("id").value(t.id)
                out.name("length_km").value(t.lengthKm)
                out.name("path").beginArray()
                t.path?.let { path ->
                    for (p in path) {
                        out.beginArray()
                        out.value(p[0])
                        out.value(p[1])
                        out.endArray()
                    }
                }
                out.endArray()
                out.endObject()
            }
            out.endArray()
        }
        g.spans?.let { spans ->
            out.name("spans").beginArray()
            for (s in spans) {
                out.beginObject()
                out.name("track").value(s.track)
                out.name("from").value(s.from)
                out.name("to").value(s.to)
                out.name("from_km").value(s.fromKm)
                out.name("to_km").value(s.toKm)
                out.endObject()
            }
            out.endArray()
        }
        out.endObject()
    }
}
