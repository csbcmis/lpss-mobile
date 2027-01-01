package org.lpss.mobile.scan

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.query.PermitStatus
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** 播放取樣率 */
const val SAMPLE_RATE = 44_100

/** 盤查的提示音：每聲的頻率與長度、響幾聲。 */
enum class PlateSound(private val frequencyHz: Int, private val pulseMs: Int, private val pulses: Int) {
    /** 「嗶」：讀到車牌。短促高音，像超商刷條碼 */
    READ(2700, 100, 1),

    /** 「嘟嘟」：查無車證。音調明顯較低，不看螢幕也分得出來 */
    NO_PERMIT(900, 160, 2);

    fun samples(): ShortArray {
        val pulse = SAMPLE_RATE * pulseMs / 1000
        val period = pulse + SAMPLE_RATE * GAP_MS / 1000
        val fade = SAMPLE_RATE * FADE_MS / 1000f
        return ShortArray(period * (pulses - 1) + pulse) { n ->
            val i = n % period
            if (i >= pulse) return@ShortArray 0
            val envelope = min(1f, min(i, pulse - 1 - i) / fade)
            (sin(2 * PI * frequencyHz * i / SAMPLE_RATE) * envelope * 0.95 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private companion object {
        /** 兩聲之間的靜音 */
        const val GAP_MS = 90
        /** 頭尾淡入淡出，避免爆音 */
        const val FADE_MS = 4
    }
}

/** 查無車證響「嘟嘟」；其他（含過期、手機上還沒有車證資料）響「嗶」。 */
fun plateSound(check: PermitCheck?): PlateSound =
    if (check?.status == PermitStatus.NOT_FOUND) PlateSound.NO_PERMIT else PlateSound.READ

/**
 * 播放一種提示音，跟著媒體音量。
 * 系統內建的 `ToneGenerator` 音調偏低，在戶外聽不清楚，所以自己產生波形。
 * 建立失敗就沒有聲音，不影響盤查。
 */
class BeepPlayer(sound: PlateSound) : AutoCloseable {

    private val track: AudioTrack? = try {
        val samples = sound.samples()
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .also { it.write(samples, 0, samples.size) }
    } catch (e: RuntimeException) {
        Log.e(TAG, "建立提示音失敗，讀到車牌時不會有聲音", e)
        null
    }

    /** 從頭播放一次（上一聲還沒播完就重來）。回傳有沒有播出。 */
    fun play(): Boolean {
        val t = track ?: return false
        return try {
            t.stop()
            t.reloadStaticData()
            t.play()
            true
        } catch (e: IllegalStateException) {
            Log.e(TAG, "播放提示音失敗", e)
            false
        }
    }

    override fun close() {
        track?.release()
    }
}
