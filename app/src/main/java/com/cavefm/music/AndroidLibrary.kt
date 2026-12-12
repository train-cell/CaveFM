package com.cavefm.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.cavefm.audio.dsp.MusicalBedSynth
import com.cavefm.audio.dsp.TalkoverBedStyle
import com.cavefm.audio.dsp.WavCodec
import java.io.File

/** Read-only SAF catalog. Keep content Uris (no raw storage paths or broad media permission). */
internal class AndroidLibrary(
    private val context: Context,
) {
    fun scan(tree: String): List<LocalAudioTrack> {
        val root = Uri.parse(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getTreeDocumentId(root))
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val tracks = mutableListOf<LocalAudioTrack>()
        context.contentResolver.query(children, cols, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                val mime =
                    when (name.substringAfterLast('.').lowercase()) {
                        "flac" -> "audio/flac"
                        "mp3" -> "audio/mpeg"
                        "ogg" -> "audio/ogg"
                        else -> cursor.getString(2).orEmpty()
                    }
                if (!LocalFolderMusicSource.isSupportedAudio(mime))continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(root, cursor.getString(0))
                val metadata = MediaMetadataRetriever()
                try {
                    metadata.setDataSource(context, uri)
                    val length = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: continue
                    if (length <= 0)continue
                    tracks +=
                        LocalAudioTrack(
                            uri.toString(),
                            metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name,
                            metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                            length,
                            mime,
                        )
                } catch (_: RuntimeException) {
                    // A single unreadable item must not take the whole library offline.
                } finally {
                    metadata.release()
                }
            }
        }
        return tracks.sortedWith(compareBy({ it.title.lowercase() }, { it.uri }))
    }

    fun demoBed(): Uri {
        val file = File(context.cacheDir, "demo-bed-v1.wav")
        if (!file.exists()) {
            val first = MusicalBedSynth.generate(TalkoverBedStyle.LOFI_PIANO, 24000, 25f)
            val second = MusicalBedSynth.generate(TalkoverBedStyle.SUB_PULSE, 24000, 35f)
            val keys = MusicalBedSynth.generate(TalkoverBedStyle.LOFI_PIANO, 24000, 35f, seed = 41L)
            val pcm =
                ShortArray(first.size + second.size) { i ->
                    val j = i - first.size
                    val x = if (j < 0) first[i] else keys[j] * .64f + second[j] * .55f
                    (x.coerceIn(-1f, 1f) * 22000).toInt().toShort()
                }
            val tmp = File.createTempFile("demo", ".tmp", context.cacheDir)
            try {
                tmp.writeBytes(WavCodec.encode(pcm, 24000))
                check(tmp.renameTo(file))
            } finally {
                tmp.delete()
            }
        }
        return Uri.fromFile(file)
    }
}
