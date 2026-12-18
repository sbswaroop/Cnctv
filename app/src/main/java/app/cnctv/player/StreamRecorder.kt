package app.cnctv.player

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.cnctv.data.model.Channel
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class StreamRecorder(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onRecordingStarted(channelName: String)
        fun onRecordingProgress(elapsedSeconds: Int, totalBytes: Long)
        fun onRecordingStopped(savedLocation: String)
        fun onRecordingError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val isRecordingFlag = AtomicBoolean(false)
    private var recordingThread: Thread? = null
    private var recStartMs: Long = 0L
    @Volatile private var activeTreeUri: String = ""

    private val timerTickRunnable = object : Runnable {
        override fun run() {
            if (!isRecordingFlag.get()) return
            val elapsed = ((System.currentTimeMillis() - recStartMs) / 1000L).toInt().coerceAtLeast(0)
            listener.onRecordingProgress(elapsed, 0L)
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    private data class ResolvedHls(val videoUrl: String, val audioUrl: String?)

    fun isRecording(): Boolean = isRecordingFlag.get()

    fun start(channel: Channel, currentCandidate: PlaybackCandidate?, customTreeUri: String = "") {
        activeTreeUri = customTreeUri.trim()
        if (!isRecordingFlag.compareAndSet(false, true)) return
        executor.execute {
            recordingThread = Thread.currentThread()
            var outputStream: OutputStream? = null
            var savedLabel = ""
            var mediaStoreUri: android.net.Uri? = null
            val startMs = System.currentTimeMillis()
            recStartMs = startMs
            var totalBytes = 0L

            try {
                val target = resolveRecordableHls(channel, currentCandidate)
                if (target == null) {
                    isRecordingFlag.set(false)
                    mainHandler.post { listener.onRecordingError("No recordable HLS stream found for ${channel.name}") }
                    return@execute
                }

                val resolved = resolveVariantPlaylists(target.url, target.userAgent, target.cookie, target.headers)
                val variantUrl = resolved.videoUrl
                val audioVariantUrl = resolved.audioUrl
                val initialPlaylist = fetchText(variantUrl, target.userAgent, target.cookie, target.headers)
                val isFmp4 = initialPlaylist?.contains("#EXT-X-MAP:") == true
                val useDemuxedMuxer = audioVariantUrl != null

                val safeName = channel.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32)
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

                mainHandler.post {
                    listener.onRecordingStarted(channel.name)
                    mainHandler.removeCallbacks(timerTickRunnable)
                    mainHandler.postDelayed(timerTickRunnable, 1_000L)
                }

                if (useDemuxedMuxer && audioVariantUrl != null) {
                    val fileName = "${safeName}_$ts.mp4"
                    val tmpMuxFile = File(context.cacheDir, "rec_mux_${System.currentTimeMillis()}.mp4")
                    try {
                        totalBytes = recordDemuxedWithMuxer(
                            videoPlaylistUrl = variantUrl,
                            audioPlaylistUrl = audioVariantUrl,
                            initialVideoPlaylist = initialPlaylist,
                            target = target,
                            outFile = tmpMuxFile
                        )
                        if (totalBytes > 0L && tmpMuxFile.exists() && tmpMuxFile.length() > 0L) {
                            val opened = openVideoOutput(fileName, "video/mp4")
                            outputStream = opened.first
                            savedLabel = opened.second
                            mediaStoreUri = opened.third
                            FileInputStream(tmpMuxFile).use { fis ->
                                fis.copyTo(outputStream)
                            }
                            outputStream.flush()
                            outputStream.close()
                            outputStream = null
                            totalBytes = tmpMuxFile.length()
                        }
                    } finally {
                        tmpMuxFile.delete()
                    }
                } else {
                    val tmpMuxFile = File(context.cacheDir, "rec_ts_mux_${System.currentTimeMillis()}.mp4")
                    val rawFallbackExt = if (isFmp4) "mp4" else "ts"
                    val rawFallbackMime = if (isFmp4) "video/mp4" else "video/mp2t"
                    val muxRes = recordSinglePlaylistToMp4OrRaw(
                        variantUrl = variantUrl,
                        initialPlaylist = initialPlaylist,
                        target = target,
                        outMp4File = tmpMuxFile,
                        fallbackExt = rawFallbackExt,
                        fallbackMime = rawFallbackMime,
                        baseName = "${safeName}_$ts"
                    )
                    try {
                        if (muxRes.usedMp4 && tmpMuxFile.exists() && tmpMuxFile.length() > 0L) {
                            val fileName = "${safeName}_$ts.mp4"
                            val opened = openVideoOutput(fileName, "video/mp4")
                            outputStream = opened.first
                            savedLabel = opened.second
                            mediaStoreUri = opened.third
                            FileInputStream(tmpMuxFile).use { fis ->
                                fis.copyTo(outputStream)
                            }
                            outputStream.flush()
                            outputStream.close()
                            outputStream = null
                            totalBytes = tmpMuxFile.length()
                        } else {
                            totalBytes = muxRes.rawBytesWritten
                            savedLabel = muxRes.rawLabel
                            mediaStoreUri = muxRes.rawUri
                        }
                    } finally {
                        tmpMuxFile.delete()
                    }
                }

                val finalLabel = if (totalBytes > 0L) savedLabel else "No data recorded"
                mainHandler.post {
                    mainHandler.removeCallbacks(timerTickRunnable)
                    if (totalBytes > 0L) listener.onRecordingStopped(finalLabel)
                    else listener.onRecordingError("Recording stopped with no data captured")
                }
            } catch (_: InterruptedException) {
                val finalLabel = if (totalBytes > 0L) savedLabel else "No data recorded"
                mainHandler.post {
                    mainHandler.removeCallbacks(timerTickRunnable)
                    if (totalBytes > 0L) listener.onRecordingStopped(finalLabel)
                    else listener.onRecordingError("Recording stopped with no data captured")
                }
            } catch (e: Exception) {
                mainHandler.post { mainHandler.removeCallbacks(timerTickRunnable) }
                if (totalBytes > 0L) {
                    val okLabel = savedLabel
                    mainHandler.post { listener.onRecordingStopped(okLabel) }
                } else {
                    mainHandler.post { listener.onRecordingError("Record error: ${e.message ?: "failed"}") }
                }
            } finally {
                isRecordingFlag.set(false)
                recordingThread = null
                mainHandler.post { mainHandler.removeCallbacks(timerTickRunnable) }
                try {
                    outputStream?.flush()
                } catch (_: Exception) {
                }
                try {
                    outputStream?.close()
                } catch (_: Exception) {
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaStoreUri != null) {
                    try {
                        if (totalBytes > 0L) {
                            val doneValues = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                            context.contentResolver.update(mediaStoreUri, doneValues, null, null)
                        } else {
                            context.contentResolver.delete(mediaStoreUri, null, null)
                        }
                    } catch (_: Exception) {
                    }
                } else if (totalBytes > 0L && savedLabel.startsWith("/")) {
                    try {
                        MediaScannerConnection.scanFile(context, arrayOf(savedLabel), null, null)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    fun stop() {
        if (isRecordingFlag.compareAndSet(true, false)) {
            recordingThread?.interrupt()
        }
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    private fun resolveRecordableHls(channel: Channel, currentCandidate: PlaybackCandidate?): PlaybackCandidate? {
        if (currentCandidate is PlaybackCandidate.BridgeProxyHls || currentCandidate is PlaybackCandidate.DirectHls) {
            return currentCandidate
        }
        // Try fetching decrypted bridge proxy HLS first (handles DRM channels!)
        for ((idx, src) in channel.sources.withIndex()) {
            try {
                val enc = URLEncoder.encode(src.rawCncId, "UTF-8")
                val body = fetchText("${src.addonBase}/stream/tv/$enc.json", "cnc-tv/1.0", "")
                if (!body.isNullOrBlank()) {
                    val cands = StreamResolver.parseBridgeStreamResponse(body, idx, src.provider)
                    val proxy = cands.firstOrNull { it is PlaybackCandidate.BridgeProxyHls }
                    if (proxy != null) return proxy
                    val hls = cands.firstOrNull { it is PlaybackCandidate.DirectHls }
                    if (hls != null) return hls
                }
            } catch (_: Exception) {
            }
        }
        // Fallback to any direct HLS in catalog
        return StreamResolver.buildDirectCandidates(channel)
            .firstOrNull { it is PlaybackCandidate.DirectHls }
    }

    private data class SingleRecResult(
        val usedMp4: Boolean,
        val rawBytesWritten: Long,
        val rawLabel: String,
        val rawUri: android.net.Uri?
    )

    private fun recordSinglePlaylistToMp4OrRaw(
        variantUrl: String,
        initialPlaylist: String?,
        target: PlaybackCandidate,
        outMp4File: File,
        fallbackExt: String,
        fallbackMime: String,
        baseName: String
    ): SingleRecResult {
        val muxer = MediaMuxer(outMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var muxerFailed = false
        var outVideoTrack = -1
        var outAudioTrack = -1
        var muxerBasePtsUs = 0L

        var rawStream: OutputStream? = null
        var rawLabel = ""
        var rawUri: android.net.Uri? = null
        var rawBytesWritten = 0L

        val seen = LinkedHashSet<String>()
        var cachedKeyUrl: String? = null
        var cachedKeyBytes: ByteArray? = null
        var initBytes: ByteArray? = null
        var rawWroteInit = false
        var mediaSeq = 0L
        var firstPassPlaylist = initialPlaylist
        var isFirstPass = true

        try {
            while (isRecordingFlag.get() && !Thread.currentThread().isInterrupted) {
                val playlist = firstPassPlaylist ?: fetchText(variantUrl, target.userAgent, target.cookie, target.headers)
                firstPassPlaylist = null
                if (playlist.isNullOrBlank()) {
                    try {
                        Thread.sleep(1000)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val lines = playlist.lines()
                if (isFirstPass) {
                    val segUrls = lines.asSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .map { resolveUrl(variantUrl, it) }
                        .toList()
                    if (segUrls.size > 2) {
                        segUrls.dropLast(2).forEach { seen.add(it) }
                    }
                    isFirstPass = false
                }

                var currentKeyMethod: String? = null
                var currentKeyUri: String? = null
                var currentKeyIv: String? = null
                var seqCursor = mediaSeq
                var fetchedAny = false

                for (rawLine in lines) {
                    if (!isRecordingFlag.get()) break
                    val line = rawLine.trim()
                    when {
                        line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                            seqCursor = line.substringAfter(":").trim().toLongOrNull() ?: seqCursor
                            mediaSeq = seqCursor
                        }
                        line.startsWith("#EXT-X-MAP:") -> {
                            val mapUri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                            if (!mapUri.isNullOrBlank() && initBytes == null) {
                                initBytes = fetchBytes(resolveUrl(variantUrl, mapUri), target.userAgent, target.cookie, target.headers)
                            }
                        }
                        line.startsWith("#EXT-X-KEY:") -> {
                            currentKeyMethod = Regex("""METHOD=([^,]+)""").find(line)?.groupValues?.get(1)?.trim()
                            currentKeyUri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                            currentKeyIv = Regex("""IV=0x([0-9a-fA-F]+)""").find(line)?.groupValues?.get(1)
                            if (currentKeyMethod != null && currentKeyMethod != "NONE" && currentKeyMethod != "AES-128") {
                                throw IllegalStateException("Encrypted stream ($currentKeyMethod) cannot be recorded")
                            }
                        }
                        line.isNotEmpty() && !line.startsWith("#") -> {
                            val segUrl = resolveUrl(variantUrl, line)
                            if (segUrl !in seen) {
                                seen.add(segUrl)
                                while (seen.size > 500) {
                                    val first = seen.first()
                                    seen.remove(first)
                                }
                                var bytes = fetchBytes(segUrl, target.userAgent, target.cookie, target.headers)
                                if (bytes != null && bytes.isNotEmpty()) {
                                    if (currentKeyMethod == "AES-128" && !currentKeyUri.isNullOrBlank()) {
                                        val absKeyUrl = resolveUrl(variantUrl, currentKeyUri!!)
                                        if (cachedKeyUrl != absKeyUrl || cachedKeyBytes == null) {
                                            cachedKeyBytes = fetchBytes(absKeyUrl, target.userAgent, target.cookie, target.headers)
                                            cachedKeyUrl = absKeyUrl
                                        }
                                        val keyBytes = cachedKeyBytes
                                        if (keyBytes != null && keyBytes.size == 16) {
                                            bytes = decryptAes128(bytes, keyBytes, currentKeyIv, seqCursor)
                                        }
                                    }
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        fetchedAny = true
                                        if (!muxerFailed) {
                                            val segFile = writeTempSegment(initBytes, bytes, "mux")
                                            if (segFile != null) {
                                                try {
                                                    if (!muxerStarted) {
                                                        val vFmt = probeTrackFormat(segFile, "video/")
                                                        val aFmt = probeTrackFormat(segFile, "audio/")
                                                        if (vFmt != null || aFmt != null) {
                                                            if (vFmt != null) outVideoTrack = muxer.addTrack(vFmt)
                                                            if (aFmt != null) outAudioTrack = muxer.addTrack(aFmt)
                                                            muxer.start()
                                                            muxerStarted = true
                                                        } else {
                                                            muxerFailed = true
                                                        }
                                                    }
                                                    if (muxerStarted) {
                                                        muxerBasePtsUs = appendSyncedMuxedSegment(
                                                            segFile, muxer, outVideoTrack, outAudioTrack, muxerBasePtsUs
                                                        )
                                                    }
                                                } catch (_: Exception) {
                                                    if (!muxerStarted) muxerFailed = true
                                                } finally {
                                                    segFile.delete()
                                                }
                                            }
                                        }
                                        if (muxerFailed) {
                                            if (rawStream == null) {
                                                val opened = openVideoOutput("$baseName.$fallbackExt", fallbackMime)
                                                rawStream = opened.first
                                                rawLabel = opened.second
                                                rawUri = opened.third
                                            }
                                            if (!rawWroteInit && initBytes != null && initBytes.isNotEmpty()) {
                                                rawStream?.write(initBytes)
                                                rawBytesWritten += initBytes.size
                                                rawWroteInit = true
                                            }
                                            rawStream?.write(bytes)
                                            rawStream?.flush()
                                            rawBytesWritten += bytes.size
                                        }
                                    }
                                }
                            }
                            seqCursor++
                        }
                    }
                }

                if (!fetchedAny && isRecordingFlag.get()) {
                    try {
                        Thread.sleep(1000)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        } finally {
            try {
                if (muxerStarted) muxer.stop()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
            try {
                rawStream?.flush()
                rawStream?.close()
            } catch (_: Exception) {
            }
        }

        return SingleRecResult(
            usedMp4 = !muxerFailed && muxerStarted,
            rawBytesWritten = rawBytesWritten,
            rawLabel = rawLabel,
            rawUri = rawUri
        )
    }

    private fun appendSyncedMuxedSegment(
        file: File,
        muxer: MediaMuxer,
        outVideoTrack: Int,
        outAudioTrack: Int,
        basePtsOffsetUs: Long
    ): Long {
        val extractor = MediaExtractor()
        var segMinPts = Long.MAX_VALUE
        var segMaxPts = 0L
        try {
            extractor.setDataSource(file.absolutePath)
            var inVideoTrack = -1
            var inAudioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && inVideoTrack < 0) inVideoTrack = i
                else if (mime.startsWith("audio/") && inAudioTrack < 0) inAudioTrack = i
            }
            if (inVideoTrack >= 0 && outVideoTrack >= 0) extractor.selectTrack(inVideoTrack)
            if (inAudioTrack >= 0 && outAudioTrack >= 0) extractor.selectTrack(inAudioTrack)

            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val sampleTrack = extractor.sampleTrackIndex
                if (sampleTrack < 0) break
                val size = extractor.readSampleData(buf, 0)
                if (size < 0) break
                val samplePts = extractor.sampleTime
                if (samplePts >= 0L) {
                    if (samplePts < segMinPts) segMinPts = samplePts
                    if (samplePts > segMaxPts) segMaxPts = samplePts
                }
                val relPts = if (segMinPts != Long.MAX_VALUE && samplePts >= segMinPts) {
                    samplePts - segMinPts
                } else 0L
                info.offset = 0
                info.size = size
                info.presentationTimeUs = basePtsOffsetUs + relPts
                info.flags = extractor.sampleFlags

                val targetOut = when (sampleTrack) {
                    inVideoTrack -> outVideoTrack
                    inAudioTrack -> outAudioTrack
                    else -> -1
                }
                if (targetOut >= 0) {
                    muxer.writeSampleData(targetOut, buf, info)
                }
                extractor.advance()
            }
        } catch (_: Exception) {
        } finally {
            extractor.release()
        }
        return if (segMinPts != Long.MAX_VALUE && segMaxPts >= segMinPts) {
            basePtsOffsetUs + (segMaxPts - segMinPts) + 33_333L
        } else {
            basePtsOffsetUs
        }
    }

    private fun recordDemuxedWithMuxer(
        videoPlaylistUrl: String,
        audioPlaylistUrl: String,
        initialVideoPlaylist: String?,
        target: PlaybackCandidate,
        outFile: File
    ): Long {
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var outVideoTrack = -1
        var outAudioTrack = -1
        var vInitBytes: ByteArray? = null
        var aInitBytes: ByteArray? = null
        val seenVideo = LinkedHashSet<String>()
        val seenAudio = LinkedHashSet<String>()
        var firstPass = true
        var firstVideoPl = initialVideoPlaylist
        var totalSamples = 0L
        var videoPtsOffsetUs = 0L
        var audioPtsOffsetUs = 0L

        try {
            while (isRecordingFlag.get() && !Thread.currentThread().isInterrupted) {
                val vPl = firstVideoPl ?: fetchText(videoPlaylistUrl, target.userAgent, target.cookie, target.headers)
                firstVideoPl = null
                val aPl = fetchText(audioPlaylistUrl, target.userAgent, target.cookie, target.headers)
                if (vPl.isNullOrBlank() || aPl.isNullOrBlank()) {
                    try {
                        Thread.sleep(1000)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val vSegs = parseSegments(videoPlaylistUrl, vPl)
                val aSegs = parseSegments(audioPlaylistUrl, aPl)
                if (vSegs.initUrl != null && vInitBytes == null) {
                    vInitBytes = fetchBytes(vSegs.initUrl, target.userAgent, target.cookie, target.headers)
                }
                if (aSegs.initUrl != null && aInitBytes == null) {
                    aInitBytes = fetchBytes(aSegs.initUrl, target.userAgent, target.cookie, target.headers)
                }

                if (firstPass) {
                    if (vSegs.urls.size > 2) vSegs.urls.dropLast(2).forEach { seenVideo.add(it) }
                    if (aSegs.urls.size > 2) aSegs.urls.dropLast(2).forEach { seenAudio.add(it) }
                    firstPass = false
                }

                val newV = vSegs.urls.filter { it !in seenVideo }
                val newA = aSegs.urls.filter { it !in seenAudio }
                if (newV.isEmpty() && newA.isEmpty()) {
                    try {
                        Thread.sleep(1000)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val pairCount = maxOf(newV.size, newA.size)
                for (idx in 0 until pairCount) {
                    if (!isRecordingFlag.get()) break
                    val vUrl = newV.getOrNull(idx)
                    val aUrl = newA.getOrNull(idx)
                    val vTmp = if (vUrl != null) {
                        seenVideo.add(vUrl)
                        writeTempSegment(vInitBytes, fetchBytes(vUrl, target.userAgent, target.cookie, target.headers), "v")
                    } else null
                    val aTmp = if (aUrl != null) {
                        seenAudio.add(aUrl)
                        writeTempSegment(aInitBytes, fetchBytes(aUrl, target.userAgent, target.cookie, target.headers), "a")
                    } else null

                    try {
                        if (!muxerStarted && vTmp != null && aTmp != null) {
                            val vFmt = probeTrackFormat(vTmp, "video/")
                            val aFmt = probeTrackFormat(aTmp, "audio/")
                            if (vFmt != null && aFmt != null) {
                                outVideoTrack = muxer.addTrack(vFmt)
                                outAudioTrack = muxer.addTrack(aFmt)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        if (muxerStarted) {
                            if (vTmp != null && outVideoTrack >= 0) {
                                val res = appendSamples(vTmp, "video/", muxer, outVideoTrack, videoPtsOffsetUs)
                                videoPtsOffsetUs = res.first
                                totalSamples += res.second
                            }
                            if (aTmp != null && outAudioTrack >= 0) {
                                val res = appendSamples(aTmp, "audio/", muxer, outAudioTrack, audioPtsOffsetUs)
                                audioPtsOffsetUs = res.first
                                totalSamples += res.second
                            }
                        }
                    } finally {
                        vTmp?.delete()
                        aTmp?.delete()
                    }
                }
            }
        } finally {
            try {
                if (muxerStarted) muxer.stop()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
        return if (totalSamples > 0L && outFile.exists()) outFile.length() else 0L
    }

    private data class ParsedSegs(val initUrl: String?, val urls: List<String>)

    private fun parseSegments(playlistUrl: String, playlist: String): ParsedSegs {
        var initUrl: String? = null
        val urls = ArrayList<String>()
        for (raw in playlist.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                    if (!uri.isNullOrBlank()) initUrl = resolveUrl(playlistUrl, uri)
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    urls.add(resolveUrl(playlistUrl, line))
                }
            }
        }
        return ParsedSegs(initUrl, urls)
    }

    private fun writeTempSegment(initBytes: ByteArray?, segBytes: ByteArray?, prefix: String): File? {
        if (segBytes == null || segBytes.isEmpty()) return null
        val f = File(context.cacheDir, "seg_${prefix}_${System.nanoTime()}.mp4")
        FileOutputStream(f).use { fos ->
            if (initBytes != null && initBytes.isNotEmpty()) fos.write(initBytes)
            fos.write(segBytes)
        }
        return f
    }

    private fun probeTrackFormat(file: File, mimePrefix: String): MediaFormat? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith(mimePrefix) == true) {
                    return fmt
                }
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    private fun appendSamples(
        file: File,
        mimePrefix: String,
        muxer: MediaMuxer,
        outTrack: Int,
        ptsOffsetUs: Long
    ): Pair<Long, Int> {
        val extractor = MediaExtractor()
        var lastPtsUs = ptsOffsetUs
        var count = 0
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith(mimePrefix) == true) {
                    trackIdx = i
                    break
                }
            }
            if (trackIdx < 0) return ptsOffsetUs to 0
            extractor.selectTrack(trackIdx)
            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            var basePts = -1L
            while (true) {
                val size = extractor.readSampleData(buf, 0)
                if (size < 0) break
                val samplePts = extractor.sampleTime
                if (basePts < 0L) basePts = samplePts
                val normPts = ptsOffsetUs + (samplePts - basePts).coerceAtLeast(0L)
                info.offset = 0
                info.size = size
                info.presentationTimeUs = normPts
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(outTrack, buf, info)
                lastPtsUs = normPts + 33_333L
                count++
                extractor.advance()
            }
        } catch (_: Exception) {
        } finally {
            extractor.release()
        }
        return lastPtsUs to count
    }

    private fun resolveVariantPlaylists(
        masterUrl: String,
        ua: String,
        cookie: String,
        headers: Map<String, String>
    ): ResolvedHls {
        val text = fetchText(masterUrl, ua, cookie, headers) ?: return ResolvedHls(masterUrl, null)
        if (!text.contains("#EXT-X-STREAM-INF")) return ResolvedHls(masterUrl, null)

        var bestBw = -1L
        var bestUrl = masterUrl
        var bestAudioGroup: String? = null
        val audioGroups = HashMap<String, String>()
        val lines = text.lines()

        for (raw in lines) {
            val l = raw.trim()
            if (l.startsWith("#EXT-X-MEDIA:") && l.contains("TYPE=AUDIO")) {
                val grp = Regex("""GROUP-ID="([^"]+)"""").find(l)?.groupValues?.get(1)
                val uri = Regex("""URI="([^"]+)"""").find(l)?.groupValues?.get(1)
                val isDefault = l.contains("DEFAULT=YES")
                if (!grp.isNullOrBlank() && !uri.isNullOrBlank() && (isDefault || grp !in audioGroups)) {
                    audioGroups[grp] = resolveUrl(masterUrl, uri)
                }
            }
        }

        for (i in lines.indices) {
            val l = lines[i].trim()
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val bw = Regex("""BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val audioGrp = Regex("""AUDIO="([^"]+)"""").find(l)?.groupValues?.get(1)
                val next = lines.drop(i + 1).firstOrNull { it.trim().isNotEmpty() && !it.trim().startsWith("#") }?.trim()
                if (next != null && bw >= bestBw) {
                    bestBw = bw
                    bestUrl = resolveUrl(masterUrl, next)
                    bestAudioGroup = audioGrp
                }
            }
        }
        return ResolvedHls(bestUrl, bestAudioGroup?.let { audioGroups[it] })
    }

    private fun resolveUrl(baseUrl: String, ref: String): String =
        if (ref.startsWith("http://") || ref.startsWith("https://")) ref
        else URL(URL(baseUrl), ref).toString()

    private fun openVideoOutput(fileName: String, mimeType: String): Triple<OutputStream, String, android.net.Uri?> {
        val treeUriStr = activeTreeUri
        if (treeUriStr.isNotBlank()) {
            try {
                val treeUri = Uri.parse(treeUriStr)
                val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                val docUri = DocumentsContract.createDocument(context.contentResolver, parentDocUri, mimeType, fileName)
                val os = docUri?.let { context.contentResolver.openOutputStream(it) }
                if (docUri != null && os != null) {
                    return Triple(os, "External/$fileName", null)
                }
            } catch (_: Exception) {
                // Fall back to MediaStore / local storage if USB or SAF folder is unavailable
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/cnc_tv")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                val os = uri?.let { context.contentResolver.openOutputStream(it) }
                if (uri != null && os != null) {
                    return Triple(os, "Movies/cnc_tv/$fileName", uri)
                }
            } catch (_: Exception) {
                // Fall back to public/app directory on TV firmware with restricted MediaStore
            }
        }
        try {
            @Suppress("DEPRECATION")
            val pubDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "cnc_tv"
            )
            if (pubDir.exists() || pubDir.mkdirs()) {
                val outFile = File(pubDir, fileName)
                return Triple(FileOutputStream(outFile), outFile.absolutePath, null)
            }
        } catch (_: Exception) {
            // Fall back to app-specific external movies directory
        }
        val appMoviesDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
            "cnc_tv"
        ).apply { mkdirs() }
        val appOutFile = File(appMoviesDir, fileName)
        return Triple(FileOutputStream(appOutFile), appOutFile.absolutePath, null)
    }

    private fun fetchText(
        url: String,
        ua: String,
        cookie: String,
        headers: Map<String, String> = emptyMap()
    ): String? =
        fetchBytes(url, ua, cookie, headers)?.let { String(it, Charsets.UTF_8) }

    private fun fetchBytes(
        url: String,
        ua: String,
        cookie: String,
        headers: Map<String, String> = emptyMap()
    ): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", ua.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, ivHex: String?, seq: Long): ByteArray? {
        return try {
            val iv = if (!ivHex.isNullOrBlank()) {
                val padded = ivHex.padStart(32, '0').takeLast(32)
                ByteArray(16) { i -> padded.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            } else {
                ByteBuffer.allocate(16).putLong(8, seq).array()
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            cipher.doFinal(data)
        } catch (_: Exception) {
            null
        }
    }
}
