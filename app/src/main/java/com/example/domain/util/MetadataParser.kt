package com.example.domain.util

import com.example.domain.model.ConsumptionTag
import com.example.domain.model.PlaylistEntry
import com.example.domain.model.VideoFormatOption
import com.example.domain.model.VideoMetadata
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

object MetadataParser {

    private fun JSONObject.optCleanString(key: String, fallback: String = ""): String {
        if (!has(key) || isNull(key)) return fallback
        val value = optString(key, fallback).trim()
        return if (value.isEmpty() || value == "null") fallback else value
    }

    private fun JSONObject.optSafeDouble(key: String): Double {
        if (!has(key) || isNull(key)) return 0.0
        val value = optDouble(key, 0.0)
        return if (value.isFinite() && value > 0.0) value else 0.0
    }

    fun parseJson(requestedUrl: String, jsonRaw: String): VideoMetadata {
        val root = JSONObject(jsonRaw)
        val type = root.optCleanString("_type")
        val entriesArray = root.optJSONArray("entries")

        if (type == "playlist" || (entriesArray != null && entriesArray.length() > 1)) {
            return parsePlaylist(requestedUrl, root, entriesArray ?: JSONArray())
        }

        val item = if (entriesArray != null && entriesArray.length() == 1) {
            entriesArray.optJSONObject(0) ?: root
        } else {
            root
        }

        val title = item.optCleanString("title").ifBlank { "Vídeo sem título" }
        val description = item.optCleanString("description")
        val author = item.optCleanString("uploader")
            .ifBlank { item.optCleanString("channel") }
            .ifBlank { item.optCleanString("creator") }
            .ifBlank { "Desconhecido" }
        val site = item.optCleanString("extractor_key")
            .ifBlank { item.optCleanString("extractor") }
            .ifBlank { "Web" }
        val thumbnail = extractBestThumbnail(item)
        val duration = item.optSafeDouble("duration").roundToLong().coerceAtLeast(0L)
        val uploadDate = Formatters.formatUploadDate(item.optCleanString("upload_date"))
        val viewCount = if (item.has("view_count") && !item.isNull("view_count")) {
            item.optLong("view_count", -1L).takeIf { it >= 0L }
        } else {
            null
        }
        val likeCount = if (item.has("like_count") && !item.isNull("like_count")) {
            item.optLong("like_count", -1L).takeIf { it >= 0L }
        } else {
            null
        }
        val hasDrm = item.optBoolean("is_drm", false) ||
            item.optCleanString("_drm").isNotBlank() ||
            item.optCleanString("drm_protected").equals("true", ignoreCase = true)

        val formatsArray = item.optJSONArray("formats") ?: JSONArray()
        val formatOptions = buildRealFormatOptions(formatsArray, duration)

        return VideoMetadata(
            url = item.optCleanString("webpage_url").ifBlank { requestedUrl },
            title = title,
            description = description,
            author = author,
            sourceSite = site,
            thumbnailUrl = thumbnail,
            durationSeconds = duration,
            uploadDate = uploadDate,
            viewCount = viewCount,
            likeCount = likeCount,
            isDrmProtected = hasDrm,
            isPlaylist = false,
            formatOptions = formatOptions,
        )
    }

    private fun parsePlaylist(
        requestedUrl: String,
        root: JSONObject,
        entriesArray: JSONArray,
    ): VideoMetadata {
        val entries = mutableListOf<PlaylistEntry>()
        for (i in 0 until entriesArray.length()) {
            val obj = entriesArray.optJSONObject(i) ?: continue
            val entryUrl = obj.optCleanString("webpage_url")
                .ifBlank { obj.optCleanString("url") }
                .ifBlank { obj.optCleanString("id") }
                .takeIf { it.isNotBlank() } ?: continue
            val resolvedUrl = if (entryUrl.startsWith("http")) {
                entryUrl
            } else {
                "https://www.youtube.com/watch?v=$entryUrl"
            }
            entries.add(
                PlaylistEntry(
                    id = obj.optCleanString("id").ifBlank { "$i" },
                    title = obj.optCleanString("title").ifBlank { "Item ${i + 1}" },
                    url = resolvedUrl,
                    uploader = obj.optCleanString("uploader")
                        .ifBlank { obj.optCleanString("channel") }
                        .ifBlank { root.optCleanString("uploader") },
                    durationSeconds = obj.optSafeDouble("duration").roundToLong().coerceAtLeast(0L),
                    thumbnailUrl = extractBestThumbnail(obj),
                    isSelected = true,
                ),
            )
        }

        return VideoMetadata(
            url = requestedUrl,
            title = root.optCleanString("title").ifBlank { "Playlist (${entries.size} vídeos)" },
            description = root.optCleanString("description"),
            author = root.optCleanString("uploader")
                .ifBlank { root.optCleanString("channel", "Playlist") },
            sourceSite = root.optCleanString("extractor_key", "Playlist"),
            thumbnailUrl = entries.firstOrNull()?.thumbnailUrl ?: extractBestThumbnail(root),
            durationSeconds = entries.sumOf { it.durationSeconds },
            uploadDate = "",
            viewCount = null,
            likeCount = null,
            isPlaylist = true,
            playlistEntries = entries,
            formatOptions = buildPresetOptions(
                bestAudioSize = 0L,
                bestVideoSize = 0L,
                smallestVideoSize = 0L,
            ),
        )
    }

    private fun extractBestThumbnail(obj: JSONObject): String {
        val direct = obj.optCleanString("thumbnail")
        if (direct.startsWith("http")) return direct
        val thumbs = obj.optJSONArray("thumbnails") ?: return ""
        var bestUrl = ""
        var bestWidth = -1
        for (i in 0 until thumbs.length()) {
            val t = thumbs.optJSONObject(i) ?: continue
            val url = t.optCleanString("url")
            val w = t.optInt("width", 0)
            if (url.startsWith("http") && w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl
    }

    private data class RawFmt(
        val id: String,
        val ext: String,
        val height: Int,
        val fps: Int,
        val vcodec: String,
        val acodec: String,
        val exactBytes: Long,
        val tbrKbps: Double,
        val abrKbps: Double,
        val durationSeconds: Long,
    ) {
        val hasVideo: Boolean get() = vcodec != "none" && vcodec.isNotBlank() && height > 0
        val hasAudio: Boolean get() = acodec != "none" && acodec.isNotBlank()
        val resolvedBytes: Pair<Long, Boolean>
            get() = if (exactBytes > 0L) {
                exactBytes to false
            } else {
                val kbps = if (tbrKbps > 0.0) tbrKbps else abrKbps
                val approx = if (kbps > 0.0 && durationSeconds > 0L) {
                    ((kbps * 1000.0 / 8.0) * durationSeconds).roundToLong()
                } else {
                    0L
                }
                approx to true
            }
    }

    private fun buildRealFormatOptions(
        formatsArray: JSONArray,
        durationSeconds: Long,
    ): List<VideoFormatOption> {
        val parsed = mutableListOf<RawFmt>()
        for (i in 0 until formatsArray.length()) {
            val f = formatsArray.optJSONObject(i) ?: continue
            val formatId = f.optCleanString("format_id").takeIf { it.isNotBlank() } ?: continue
            val ext = f.optCleanString("ext", "mp4").lowercase()
            if (ext == "mhtml" || ext == "jpg" || ext == "png" || ext == "webp") continue

            val vcodec = f.optCleanString("vcodec", "none")
            val acodec = f.optCleanString("acodec", "none")
            val height = if (f.isNull("height")) 0 else f.optInt("height", 0)
            val fps = f.optSafeDouble("fps").roundToLong().toInt()
            val fileSize = if (f.isNull("filesize")) 0L else f.optLong("filesize", 0L)
            val fileSizeApprox = if (f.isNull("filesize_approx")) 0L else f.optLong("filesize_approx", 0L)
            val tbr = f.optSafeDouble("tbr")
            val abr = f.optSafeDouble("abr")

            parsed.add(
                RawFmt(
                    id = formatId,
                    ext = ext,
                    height = height,
                    fps = fps,
                    vcodec = vcodec,
                    acodec = acodec,
                    exactBytes = if (fileSize > 0L) fileSize else fileSizeApprox,
                    tbrKbps = tbr,
                    abrKbps = abr,
                    durationSeconds = durationSeconds,
                ),
            )
        }

        val audioOnlyStreams = parsed.filter { !it.hasVideo && it.hasAudio }
        val bestAudio = audioOnlyStreams.maxByOrNull { it.abrKbps.coerceAtLeast(it.tbrKbps) }
        val bestAudioBytesPair = bestAudio?.resolvedBytes ?: (0L to true)

        val videoStreams = parsed.filter { it.hasVideo }
        val bestPerKey = linkedMapOf<String, RawFmt>()
        for (stream in videoStreams) {
            val normExt = if (stream.ext == "webm") "webm" else "mp4"
            val highFps = if (stream.fps > 30) stream.fps else 0
            val key = "${stream.height}_${highFps}_$normExt"
            val existing = bestPerKey[key]
            val streamScore = (if (stream.hasAudio) 1_000_000.0 else 0.0) +
                (if (stream.exactBytes > 0L) 10_000.0 else 0.0) +
                stream.tbrKbps
            val existingScore = if (existing == null) -1.0 else {
                (if (existing.hasAudio) 1_000_000.0 else 0.0) +
                    (if (existing.exactBytes > 0L) 10_000.0 else 0.0) +
                    existing.tbrKbps
            }
            if (existing == null || streamScore > existingScore) {
                bestPerKey[key] = stream
            }
        }

        val options = bestPerKey.values
            .sortedWith(
                compareByDescending<RawFmt> { it.height }
                    .thenByDescending { it.fps }
                    .thenBy { it.ext != "mp4" },
            )
            .map { v ->
                val (vBytes, vApprox) = v.resolvedBytes
                val needsAudioMerge = !v.hasAudio && bestAudio != null
                val totalBytes = if (needsAudioMerge) {
                    vBytes + bestAudioBytesPair.first
                } else {
                    vBytes
                }
                val isApprox = vApprox || (needsAudioMerge && bestAudioBytesPair.second) || totalBytes == 0L
                val selector = if (needsAudioMerge) {
                    "${v.id}+bestaudio/best"
                } else {
                    "${v.id}/best"
                }
                val resLabel = buildString {
                    append("${v.height}p")
                    if (v.fps > 30) append(" ${v.fps}fps")
                }
                val tag = when {
                    v.height <= 480 -> ConsumptionTag.DATA_SAVER
                    v.height <= 720 -> ConsumptionTag.BALANCED
                    else -> ConsumptionTag.HIGH_QUALITY
                }
                val note = if (needsAudioMerge) "Vídeo + áudio (FFmpeg)" else "Stream direto"
                VideoFormatOption(
                    id = v.id,
                    formatSelector = selector,
                    resolutionLabel = resLabel,
                    height = v.height,
                    fps = v.fps,
                    ext = if (v.ext == "webm") "WEBM" else "MP4",
                    estimatedBytes = totalBytes,
                    isApproximateSize = isApprox,
                    consumptionTag = tag,
                    isAudioOnly = false,
                    isSpecialPreset = false,
                    subtitleNote = note,
                )
            }

        val bestVideoSize = options.maxOfOrNull { it.estimatedBytes } ?: 0L
        val smallestVideoSize = options.filter { it.estimatedBytes > 0L }.minOfOrNull { it.estimatedBytes } ?: 0L

        return options + buildPresetOptions(
            bestAudioSize = bestAudioBytesPair.first,
            bestVideoSize = bestVideoSize,
            smallestVideoSize = smallestVideoSize,
        )
    }

    private fun buildPresetOptions(
        bestAudioSize: Long,
        bestVideoSize: Long,
        smallestVideoSize: Long,
    ): List<VideoFormatOption> {
        return listOf(
            VideoFormatOption(
                id = "preset_audio_mp3",
                formatSelector = "bestaudio/best",
                resolutionLabel = "Só áudio (MP3/M4A)",
                height = 0,
                fps = 0,
                ext = "MP3",
                estimatedBytes = bestAudioSize,
                isApproximateSize = true,
                consumptionTag = ConsumptionTag.DATA_SAVER,
                isAudioOnly = true,
                isSpecialPreset = true,
                audioFormat = "mp3",
                subtitleNote = "Extrai áudio em alta qualidade",
            ),
            VideoFormatOption(
                id = "preset_best",
                formatSelector = "bestvideo+bestaudio/best",
                resolutionLabel = "Melhor qualidade disponível",
                height = 9999,
                fps = 0,
                ext = "MP4",
                estimatedBytes = bestVideoSize,
                isApproximateSize = true,
                consumptionTag = ConsumptionTag.HIGH_QUALITY,
                isSpecialPreset = true,
                subtitleNote = "Automático • máxima resolução",
            ),
            VideoFormatOption(
                id = "preset_smallest",
                formatSelector = "worstvideo+worstaudio/worst",
                resolutionLabel = "Menor tamanho possível",
                height = 1,
                fps = 0,
                ext = "MP4",
                estimatedBytes = smallestVideoSize,
                isApproximateSize = true,
                consumptionTag = ConsumptionTag.DATA_SAVER,
                isSpecialPreset = true,
                subtitleNote = "Automático • economia máxima",
            ),
        )
    }

    fun classifyError(url: String, rawError: String?): String {
        val cleanedRaw = rawError.orEmpty()
            .replace(Regex("""\u001B\[[;\d]*m"""), "")
            .replace("ERROR:", "", ignoreCase = true)
            .trim()
        val lower = cleanedRaw.lowercase()
        val isTelegram = url.contains("t.me/", ignoreCase = true) ||
            url.contains("telegram.", ignoreCase = true)

        return when {
            "drm" in lower || "widevine" in lower || "fairplay" in lower || "encrypted" in lower ->
                "Este vídeo possui proteção DRM e não pode ser baixado."
            "confirm your age" in lower || "age-restricted" in lower || "inappropriate for some users" in lower ->
                "Vídeo com restrição de idade. Entre na sua conta pelo Navegador interno e salve os cookies."
            "members-only" in lower || "join this channel" in lower || "members only" in lower ->
                "Este vídeo é exclusivo para membros do canal."
            "not a bot" in lower || "sign in to confirm" in lower || "anti-robô" in lower ->
                "O YouTube pediu verificação anti-robô para este IP (comum em emuladores, servidor em nuvem ou rede móvel). Entre na conta em Mais → Navegador para usar Cookies ou tente outra rede."
            "private" in lower || "login" in lower || "sign in" in lower || "cookies" in lower ||
                "authentication" in lower || "logged-in" in lower ->
                "Vídeo privado ou que exige login. Entre na sua conta pelo Navegador interno em Mais → Navegador."
            "in your country" in lower || "geo-restricted" in lower || "blocked it in your country" in lower ->
                "Vídeo bloqueado ou restrito no seu país."
            "429" in lower || "too many requests" in lower ->
                "Muitas requisições seguidas. Aguarde alguns minutos e tente novamente."
            "403" in lower || "forbidden" in lower ->
                "Acesso bloqueado pelo servidor (HTTP 403). Atualize o yt-dlp em Mais → Ajustes ou tente salvar cookies."
            "unable to resolve" in lower || "name or service not known" in lower ||
                "no address associated" in lower || "nodename nor servname" in lower ->
                "Sem conexão com a internet ou falha de DNS. Verifique seu Wi-Fi/dados móveis."
            "timed out" in lower || "timeout" in lower || "connection reset" in lower ||
                "connection refused" in lower || "network is unreachable" in lower ->
                "Sem conexão ou o servidor demorou para responder. Verifique sua internet e tente de novo."
            "ssl" in lower || "certificate" in lower ->
                "Erro de certificado SSL seguro. Confira a data e hora do aparelho ou troque de rede."
            "unsupported url" in lower || "no suitable" in lower ->
                if (isTelegram) {
                    "Não foi possível extrair deste link do Telegram. Verifique se é um canal público no formato t.me/canal/123."
                } else {
                    "Site ou link ainda não suportado pelo yt-dlp."
                }
            "not available" in lower || "unavailable" in lower || "removed" in lower ||
                "deleted" in lower || "404" in lower || "does not exist" in lower ->
                "Vídeo indisponível, removido ou privado."
            "indisponível neste dispositivo" in lower || "motor yt-dlp" in lower ->
                "Motor yt-dlp indisponível neste dispositivo. Tente reiniciar o app."
            isTelegram ->
                "Falha ao obter o vídeo do Telegram. Apenas publicações de canais públicos (t.me/canal/123) são compatíveis."
            cleanedRaw.isBlank() ->
                "Não foi possível analisar este link. Confira a URL e tente novamente."
            else ->
                "Erro ao analisar: ${cleanedRaw.lines().firstOrNull().orEmpty().take(180)}"
        }
    }
}
