package com.rabbitc.subway.utils

import android.content.Context
import com.rabbitc.subway.data.CheckInRecord
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把打卡记录导出为 Markdown 文档。
 *
 * <p>文件保存在应用外部私有目录 Download 子目录下，
 * 命名格式为打卡记录_YYYY-MM.md（导出全部时为打卡记录_全部.md）。
 * 备注与小作文按 Markdown 原文写入，导出后保留加粗、列表等格式。</p>
 */
class CheckInMarkdownExporter private constructor() {

    companion object {
        /**
         * 导出记录为 Markdown 文件。
         *
         * @param records   要导出的记录（调用方决定全部还是本月）
         * @param monthOnly true 时文件名按当前月份命名
         * @return 写入成功的文件，失败返回 null
         */
        @JvmStatic
        fun export(context: Context, records: List<CheckInRecord>, monthOnly: Boolean): File? {
            val month = SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(Date())
            val fileName = if (monthOnly) "打卡记录_$month.md" else "打卡记录_全部.md"
            val downloadDir = File(context.getExternalFilesDir(null), "Download")
            var dir: File? = downloadDir
            if (!downloadDir.exists() && !downloadDir.mkdirs()) {
                dir = context.getExternalFilesDir(null)
            }
            val targetDir = dir ?: return null
            val outFile = File(targetDir, fileName)

            val md = StringBuilder()
            md.append("# 打卡记录\n\n")
            if (monthOnly) {
                md.append("> 导出月份：").append(month).append("，共 ").append(records.size).append(" 条\n\n")
            } else {
                md.append("> 导出时间：")
                    .append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()))
                    .append("，共 ").append(records.size).append(" 条\n\n")
            }

            val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            for (r in records) {
                val rawDate = r.date
                val date = if (rawDate.isNullOrEmpty())
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(r.timestamp))
                else
                    rawDate
                val city = r.city
                val note = r.note
                val essay = r.essay
                val images = r.images
                val imageBase64 = r.imageBase64
                md.append("## ").append(date).append(' ')
                    .append(r.station ?: "").append("站")
                if (!city.isNullOrEmpty()) {
                    md.append("（").append(city).append("）")
                }
                md.append("\n\n")

                md.append("- 时间：").append(timeFmt.format(Date(r.timestamp))).append('\n')
                md.append("- 距离：").append(r.getDistanceText()).append('\n')
                val photoCount = if (images != null) images.size
                else (if (!imageBase64.isNullOrEmpty()) 1 else 0)
                md.append("- 照片：").append(photoCount).append(" 张\n")
                if (!note.isNullOrEmpty()) {
                    md.append("- 备注：").append(note.trim()).append('\n')
                }
                md.append('\n')
                if (!essay.isNullOrEmpty()) {
                    md.append(essay.trim()).append("\n\n")
                }
                md.append("---\n\n")
            }

            return try {
                OutputStreamWriter(FileOutputStream(outFile), StandardCharsets.UTF_8).use { writer ->
                    writer.write(md.toString())
                }
                outFile
            } catch (e: IOException) {
                null
            }
        }
    }
}
