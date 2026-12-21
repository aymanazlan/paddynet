package com.paddynet.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.min

/** Result of one diagnosis. [probabilities] follow the order of [PaddyClassifier.LABELS]. */
class Prediction(
    val probabilities: FloatArray,
    val topIndex: Int,
    val inferenceMs: Long,
    val views: Int,
    /** Share of pixels that look like leaf tissue (green, yellow or brown). */
    val leafRatio: Float,
) {
    /** False when the photo is probably not a rice leaf (e.g. a bottle or a wall). */
    val isLeaf: Boolean get() = leafRatio >= PaddyClassifier.MIN_LEAF_RATIO

    val label: String get() = PaddyClassifier.LABELS[topIndex]
    val confidence: Float get() = probabilities[topIndex]
}

/**
 * Runs paddynet_v2_small.tflite (MobileNetV4-Small v2, also trained with outside photos;
 * exported from PyTorch with litert-torch). v1 was paddynet_production.tflite.
 *
 * Model contract (checked against the .tflite file and training images):
 *  - input  float32 [1, 3, 224, 224]  (NCHW, PyTorch layout)
 *  - pixels resized straight to 224x224, scaled to 0..1, then ImageNet mean/std normalised
 *  - output float32 [1, 4] raw logits, so softmax is applied here
 *  - class order = alphabetical folder order used by ImageFolder
 */
class PaddyClassifier(context: Context) : Closeable {

    companion object {
        const val MODEL_FILE = "paddynet_v2_small.tflite"
        const val INPUT_SIZE = 224
        val LABELS = arrayOf("Bacterial Leaf Blight", "Blast", "Brown Spot", "Normal")

        /** Below this the model is not sure: the farmer is asked to retake the photo, and the scan counts for no outbreak. */
        const val LOW_CONFIDENCE = 0.70f
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        /** Brightness multiplier for the third TTA view (+20%). */
        const val BRIGHTNESS_FACTOR = 1.2f

        /**
         * The model only knows 4 classes, so it gives a confident answer even for a non-leaf photo.
         * Every PaddyDoctor training image has at least 77% leaf-coloured pixels; a bottle photo had 5%.
         * Below 30% the app says "no rice leaf detected" instead of showing a diagnosis.
         */
        const val MIN_LEAF_RATIO = 0.30f

        /** Numerically stable softmax: subtract the max logit before exp(). */
        fun softmax(logits: FloatArray): FloatArray {
            val max = logits.max()
            val exps = FloatArray(logits.size) { exp(logits[it] - max) }
            val sum = exps.sum()
            return FloatArray(exps.size) { exps[it] / sum }
        }
    }

    private data class TtaView(val flip: Boolean, val brightness: Float)

    private val interpreter = Interpreter(loadModel(context), Interpreter.Options().setNumThreads(4))
    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(4 * 3 * INPUT_SIZE * INPUT_SIZE).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(LABELS.size) }

    private fun loadModel(context: Context): MappedByteBuffer =
        context.assets.openFd(MODEL_FILE).use { fd ->
            FileInputStream(fd.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }

    /**
     * Classifies [bitmap]. With [useTta] it runs 3 views (original, horizontal flip, brighter)
     * and averages their softmax probabilities.
     */
    @Synchronized
    fun classify(bitmap: Bitmap, useTta: Boolean): Prediction {
        val start = SystemClock.elapsedRealtime()
        val pixels = resizedPixels(bitmap)

        val views = if (useTta) {
            listOf(TtaView(false, 1f), TtaView(true, 1f), TtaView(false, BRIGHTNESS_FACTOR))
        } else {
            listOf(TtaView(false, 1f))
        }

        val sum = FloatArray(LABELS.size)
        for (view in views) {
            fillInput(pixels, view.flip, view.brightness)
            interpreter.run(inputBuffer, output)
            val probs = softmax(output[0])
            for (i in sum.indices) sum[i] += probs[i]
        }
        val averaged = FloatArray(sum.size) { sum[it] / views.size }
        val top = averaged.indices.maxBy { averaged[it] }

        return Prediction(averaged, top, SystemClock.elapsedRealtime() - start, views.size, leafRatio(pixels))
    }

    /** Fraction of pixels with leaf hues (yellow-brown to green, 25..170 degrees) that are not grey or dark. */
    private fun leafRatio(pixels: IntArray): Float {
        val hsv = FloatArray(3)
        var leaf = 0
        for (p in pixels) {
            Color.colorToHSV(p, hsv)
            if (hsv[0] in 25f..170f && hsv[1] >= 0.20f && hsv[2] >= 0.15f) leaf++
        }
        return leaf.toFloat() / pixels.size
    }

    /**
     * Resizes to 224x224 ARGB pixels. Halving first approximates the antialiased
     * resize PyTorch/PIL used in training, instead of one big aliased jump.
     */
    private fun resizedPixels(src: Bitmap): IntArray {
        var bmp = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
        while (bmp.width / 2 >= INPUT_SIZE && bmp.height / 2 >= INPUT_SIZE) {
            bmp = Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true)
        }
        val scaled = Bitmap.createScaledBitmap(bmp, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        return pixels
    }

    /** Writes one TTA view into [inputBuffer] in NCHW order (all R, then all G, then all B). */
    private fun fillInput(pixels: IntArray, flip: Boolean, brightness: Float) {
        val plane = INPUT_SIZE * INPUT_SIZE
        val floats = inputBuffer.asFloatBuffer()
        for (y in 0 until INPUT_SIZE) {
            for (x in 0 until INPUT_SIZE) {
                val srcX = if (flip) INPUT_SIZE - 1 - x else x
                val p = pixels[y * INPUT_SIZE + srcX]
                val r = min(1f, ((p shr 16) and 0xFF) / 255f * brightness)
                val g = min(1f, ((p shr 8) and 0xFF) / 255f * brightness)
                val b = min(1f, (p and 0xFF) / 255f * brightness)
                val i = y * INPUT_SIZE + x
                floats.put(i, (r - MEAN[0]) / STD[0])
                floats.put(plane + i, (g - MEAN[1]) / STD[1])
                floats.put(2 * plane + i, (b - MEAN[2]) / STD[2])
            }
        }
        inputBuffer.rewind()
    }

    override fun close() = interpreter.close()
}
