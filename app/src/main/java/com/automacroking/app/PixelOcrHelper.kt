package com.automacroking.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.Executors

/**
 * 오프라인 한글+영문 픽셀 OCR 도우미 (ML Kit Korean Text Recognition).
 * - 접근성 노드에 글자가 없는 게임·이미지·캔버스 화면에서도 화면 캡처로 글자 좌표를 찾는다.
 * - 네트워크 권한 없이 번들된 로컬 모델만 사용한다.
 */
class PixelOcrHelper {

    private val recognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var lastScreenshotAtMs = 0L

    fun recognizeNearPoint(
        service: AccessibilityService,
        xPx: Float,
        yPx: Float,
        onResult: (String?) -> Unit,
    ) {
        captureScreenSoftwareBitmap(service) { fullBitmap ->
            if (fullBitmap == null) {
                mainHandler.post { onResult(null) }
                return@captureScreenSoftwareBitmap
            }
            val cropW = 420.coerceAtMost(fullBitmap.width)
            val cropH = 220.coerceAtMost(fullBitmap.height)
            val left = (xPx.toInt() - cropW / 2).coerceIn(0, (fullBitmap.width - cropW).coerceAtLeast(0))
            val top = (yPx.toInt() - cropH / 2).coerceIn(0, (fullBitmap.height - cropH).coerceAtLeast(0))
            val cropped = try {
                Bitmap.createBitmap(fullBitmap, left, top, cropW, cropH)
            } catch (_: Exception) {
                fullBitmap.recycle()
                mainHandler.post { onResult(null) }
                return@captureScreenSoftwareBitmap
            }
            fullBitmap.recycle()

            val localX = xPx - left
            val localY = yPx - top
            val image = InputImage.fromBitmap(cropped, 0)
            recognizer.process(image)
                .addOnSuccessListener(ocrExecutor) { result ->
                    var bestText: String? = null
                    var bestScore = Float.MAX_VALUE
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox ?: continue
                            val text = line.text.replace('\n', ' ').trim()
                            if (text.isEmpty() || text.length > 30) continue
                            val expanded = Rect(box.left - 24, box.top - 24, box.right + 24, box.bottom + 24)
                            if (expanded.contains(localX.toInt(), localY.toInt())) {
                                val dx = box.exactCenterX() - localX
                                val dy = box.exactCenterY() - localY
                                val distSq = dx * dx + dy * dy
                                if (distSq < bestScore) {
                                    bestScore = distSq
                                    bestText = text
                                }
                            }
                        }
                    }
                    cropped.recycle()
                    mainHandler.post { onResult(bestText) }
                }
                .addOnFailureListener(ocrExecutor) {
                    cropped.recycle()
                    mainHandler.post { onResult(null) }
                }
        }
    }

    fun findTextCenterOnScreen(
        service: AccessibilityService,
        rawQuery: String,
        onResult: (Pair<Float, Float>?) -> Unit,
    ) {
        val queries = rawQuery.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (queries.isEmpty()) {
            onResult(null)
            return
        }
        captureScreenSoftwareBitmap(service) { bitmap ->
            if (bitmap == null) {
                mainHandler.post { onResult(null) }
                return@captureScreenSoftwareBitmap
            }
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener(ocrExecutor) { result ->
                    var found: Pair<Float, Float>? = null
                    outer@ for (q in queries) {
                        for (block in result.textBlocks) {
                            for (line in block.lines) {
                                if (line.text.contains(q, ignoreCase = true)) {
                                    val box = line.boundingBox ?: continue
                                    found = box.exactCenterX() to box.exactCenterY()
                                    break@outer
                                }
                            }
                        }
                    }
                    bitmap.recycle()
                    mainHandler.post { onResult(found) }
                }
                .addOnFailureListener(ocrExecutor) {
                    bitmap.recycle()
                    mainHandler.post { onResult(null) }
                }
        }
    }

    private fun captureScreenSoftwareBitmap(
        service: AccessibilityService,
        onBitmap: (Bitmap?) -> Unit,
    ) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastScreenshotAtMs
        val waitMs = if (lastScreenshotAtMs > 0L && elapsed < 1050L) (1050L - elapsed) else 0L
        val launchCapture = {
            lastScreenshotAtMs = SystemClock.elapsedRealtime()
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    ocrExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            val hwBuffer = screenshot.hardwareBuffer
                            val soft = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                wrapped?.recycle()
                                copy
                            } catch (_: Exception) {
                                null
                            } finally {
                                try {
                                    hwBuffer.close()
                                } catch (_: Exception) {
                                }
                            }
                            onBitmap(soft)
                        }

                        override fun onFailure(errorCode: Int) {
                            onBitmap(null)
                        }
                    },
                )
            } catch (_: Exception) {
                onBitmap(null)
            }
        }
        if (waitMs > 0L) {
            mainHandler.postDelayed(launchCapture, waitMs)
        } else {
            launchCapture()
        }
    }
}
