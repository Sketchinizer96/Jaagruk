package com.drivealert.core

import kotlin.math.exp
import kotlin.math.tanh

/** Single layer GRU with a sigmoid output. Same equations as torch.nn.GRU. */
class Gru private constructor(private val w: Map<String, FloatArray>) {
    private val hidden = w.getValue("bias_h").size / 3
    private val inputs = w.getValue("weight_i").size / (3 * hidden)

    private fun sigmoid(x: Float) = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()

    fun score(sequence: List<FloatArray>): Float {
        var h = FloatArray(hidden)
        val wi = w.getValue("weight_i"); val wh = w.getValue("weight_h")
        val bi = w.getValue("bias_i"); val bh = w.getValue("bias_h")
        for (x in sequence) {
            fun input(row: Int): Float { var s = bi[row]; for (k in 0 until inputs) s += wi[row * inputs + k] * x[k]; return s }
            fun state(row: Int): Float { var s = bh[row]; for (k in 0 until hidden) s += wh[row * hidden + k] * h[k]; return s }
            h = FloatArray(hidden) { j ->
                val r = sigmoid(input(j) + state(j))
                val z = sigmoid(input(hidden + j) + state(hidden + j))
                val n = tanh(input(2 * hidden + j) + r * state(2 * hidden + j))
                (1 - z) * n + z * h[j]
            }
        }
        var out = w.getValue("out_bias")[0]
        for (j in 0 until hidden) out += w.getValue("out_weight")[j] * h[j]
        return sigmoid(out)
    }

    companion object {
        /** Each line: a name followed by its numbers. */
        fun parse(text: String) = Gru(text.lineSequence().filter { it.isNotBlank() }.associate { line ->
            val p = line.trim().split(' ')
            p[0] to FloatArray(p.size - 1) { p[it + 1].toFloat() }
        })
    }
}
