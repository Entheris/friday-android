package com.friday.assistant.feature.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.VisualFrame
import com.friday.assistant.core.common.VisualSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/**
 * In-memory holder for the latest screen-share frame or camera/gallery image.
 * Frames are NEVER written to persistent storage automatically and can be cleared in one tap.
 */
object VisualContextRepository {
    val stateMachine = ProjectionStateMachine()

    private val _latestFrame = MutableStateFlow<VisualFrame?>(null)
    val latestFrame: StateFlow<VisualFrame?> = _latestFrame.asStateFlow()

    val projectionStatus: StateFlow<ProjectionStatus> = stateMachine.status

    @Volatile
    var diagnostics: DiagnosticStore? = null

    fun updateFrame(frame: VisualFrame) {
        _latestFrame.value = frame
        if (frame.source == VisualSource.SCREEN_SHARE) {
            stateMachine.onFrameCaptured()
        }
    }

    fun updateFromBitmap(
        bitmap: Bitmap,
        source: VisualSource,
        label: String = source.name,
        maxEdgePx: Int = 1024,
        jpegQuality: Int = 78,
    ): VisualFrame {
        val scaled = scaleDownIfNeeded(bitmap, maxEdgePx)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
        val frame = VisualFrame(
            jpegBytes = out.toByteArray(),
            width = scaled.width,
            height = scaled.height,
            source = source,
            label = label,
        )
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        updateFrame(frame)
        return frame
    }

    fun updateFromEncodedBytes(
        bytes: ByteArray,
        source: VisualSource,
        label: String,
    ): Boolean {
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        try {
            updateFromBitmap(decoded, source, label)
            return true
        } finally {
            decoded.recycle()
        }
    }

    fun clearFrame() {
        _latestFrame.value = null
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / maxDim.toFloat()
        val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
