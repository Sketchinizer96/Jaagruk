package com.drivealert

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker

/** The mesh drawn over the camera view while a face is found. Display only. */
class WireframeView(context: Context) : View(context) {
    private var points: FloatArray? = null   // x, y pairs, 0..1 of the camera image
    private var imageWidth = 1
    private var imageHeight = 1
    private var shut = false
    private val mesh = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GREEN; alpha = 110; strokeWidth = 1.5f }
    private val eyes = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f }

    fun show(face: FloatArray?, width: Int, height: Int, eyesShut: Boolean) {
        points = face; imageWidth = width; imageHeight = height; shut = eyesShut
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val p = points ?: return
        // Same fill-and-crop as the preview underneath, mirrored like a front camera preview.
        val scale = maxOf(width.toFloat() / imageWidth, height.toFloat() / imageHeight)
        val w = imageWidth * scale
        val h = imageHeight * scale
        val left = (width - w) / 2
        val top = (height - h) / 2
        fun x(i: Int) = width - (left + p[i * 2] * w)
        fun y(i: Int) = top + p[i * 2 + 1] * h
        for (c in FaceLandmarker.FACE_LANDMARKS_TESSELATION)
            canvas.drawLine(x(c.start()), y(c.start()), x(c.end()), y(c.end()), mesh)
        eyes.color = if (shut) RED else AMBER
        for (set in listOf(FaceLandmarker.FACE_LANDMARKS_LEFT_EYE, FaceLandmarker.FACE_LANDMARKS_RIGHT_EYE))
            for (c in set) canvas.drawLine(x(c.start()), y(c.start()), x(c.end()), y(c.end()), eyes)
    }
}
