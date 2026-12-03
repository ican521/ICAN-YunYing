package com.ican.tvplay.data

import com.ican.tvplay.data.model.Episode
import com.ican.tvplay.data.model.Video

/**
 * 集号解析：从各站源五花八门的集标题里取出「第几集」。
 *
 * 支持形如「第22集 / 第22话 / 第22期」「E161 / EP161 / E.161」「22集」「纯数字 22」。
 * 「4K」「2160P」「2024」这类不会被误当成集号：要么没有「集/话」后缀，要么不是 E 前缀。
 * 解析不出来返回 null，由调用方退回条目数 / 播放序号。
 */
object EpisodeNumber {

    /** 第 22 集 / 第 22 话 / 第 22 期 / 第 22 回 */
    private val hanPattern = Regex("""第\s*(\d{1,5})\s*[集话期回]""")

    /** E161 / EP161 / E.161（前缀不能紧跟字母数字，避免 "SEASON" 之类误命中） */
    private val prefixPattern =
        Regex("""(?<![A-Za-z0-9])(?:EP|E)\s*\.?\s*(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)

    /** S01E05 这类「季 + 集」规范命名 */
    private val seasonEpisodePattern =
        Regex("""S\d{1,2}\s*E(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)

    /** 只有「第161」没有「集」字（整条标题就是它，避免「第2季」被当成第 2 集） */
    private val bareHanPattern = Regex("""^第\s*(\d{1,5})\s*$""")

    /** 22集 / 22话（没有「第」字） */
    private val suffixPattern = Regex("""(\d{1,5})\s*[集话期回]""")

    /**
     * 兜底：标题里最后一个「独立数字」——前后不贴字母、数字、小数点、单位或时间冒号。
     * 网盘命名常是「[3.75GB] 31-66 4K第二季 31 4K.mp4」：`31-66` 是合集范围，
     * 末尾那个 31 才是这一集的编号；「2160P」「1080P-60fps」「26:22」「2023-2024」都不会命中。
     */
    private val standalonePattern =
        Regex("""(?<![A-Za-z0-9.:：])(\d{1,4})(?![A-Za-z0-9.:：])""")

    /** 标题本身就是数字：「22」 */
    private val plainPattern = Regex("""^(\d{1,5})$""")

    /** 标题末尾的媒体扩展名：「C! 深 15.mp4」里的 15 才是集号，不能被当成小数 */
    private val mediaExtPattern =
        Regex("""\.(?:mp4|mkv|m2ts|ts|rmvb|rm|mov|avi|m4v|flv|wmv|webm)$""", RegexOption.IGNORE_CASE)

    /** 解析单个集标题里的集号；解析不出返回 null */
    fun parse(title: String): Int? {
        val text = title.trim().replace(mediaExtPattern, "").trim()
        if (text.isEmpty()) return null
        // 多个候选时取最后一个：「第二季 第22集」这类序号靠后的才是集号
        hanPattern.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        seasonEpisodePattern.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        prefixPattern.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        suffixPattern.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        standalonePattern.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        bareHanPattern.find(text)?.groupValues?.getOrNull(1)?.toPositive()
            ?.let { return it }
        return plainPattern.find(text)?.groupValues?.getOrNull(1)?.toPositive()
    }

    /** 每次解析出的集号过滤掉 0 和离谱的大数（年份、分辨率残留） */
    private fun String.toPositive(): Int? =
        toIntOrNull()?.takeIf { it > 0 && it <= 2000 }

    /** 网盘类站源选集标题的体积前缀：[2.8GB] / 【512MB】/ [1.21G]，可连续出现多个 */
    private val sizePrefixPattern =
        Regex("""^\s*(?:[\[【]\s*[\d.]+\s*(?i:GB|MB|TB|KB|G|M|T|K)\s*[\]】]\s*)+""")

    /** 剔除体积前缀后的标题（播放页全屏标题、历史页电影条目用） */
    fun cleanTitle(title: String): String = title.replace(sizePrefixPattern, "").trim()

    /**
     * 列表里展示用的集数文案：解析出集号就是「第 N 集」，
     * 解析不出（电影、正片这类没有编号的）就退回剔除体积前缀的原标题。
     */
    fun episodeLabel(title: String): String =
        parse(title)?.let { "第${it}集" } ?: cleanTitle(title)

    /**
     * 一部剧的最新集号：把所有线路的每集标题都解析一遍，取最大值。
     * 全部线路都解析不出集号时，退回「条目数最多的那条线路」的长度（电影/无编号命名站源）。
     */
    fun latest(video: Video): Int {
        val lines: List<List<Episode>> = if (video.playSources.isNotEmpty()) {
            video.playSources.map { it.episodes }
        } else {
            listOf(video.episodes)
        }
        val parsed = lines.flatten().mapNotNull { parse(it.title) }
        if (parsed.isNotEmpty()) return parsed.max()
        return lines.maxOfOrNull { it.size } ?: 0
    }

    /**
     * 直接从 vod_play_url 抽最大集号（追更检测的快速路径）：
     * 不构造 PlayLine / Episode 对象，只按 $$$ 分线路、# 分集、$ 切出集标题再走 [parse]。
     * 口径与 [latest] 一致：任一标题能解析出集号就取最大值，全都解析不出才退回条目数。
     */
    fun latestFromPlayUrl(playUrl: String): Int {
        if (playUrl.isBlank()) return 0
        var max = 0
        var maxSize = 0
        for (group in playUrl.split("$$$")) {
            var size = 0
            for (segment in group.split("#")) {
                // 与 VodParse.parsePlayLines 同口径：必须「标题$地址」两段都有值才算一条
                val cut = segment.indexOf('$')
                if (cut <= 0 || cut >= segment.length - 1) continue
                val title = segment.substring(0, cut).trim()
                size++
                val value = if (title.isEmpty()) size else parse(title)
                if (value != null && value > 0 && value <= 2000 && value > max) max = value
            }
            if (size > maxSize) maxSize = size
        }
        return if (max > 0) max else maxSize
    }
}
