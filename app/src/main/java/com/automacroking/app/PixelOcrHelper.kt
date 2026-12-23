package com.automacroking.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import com.automacroking.core.condition.ScreenTextMatcher
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.Executors

/**
 * 오프라인 한글+영문 픽셀 OCR 도우미 (ML Kit Korean Text Recognition).
 * - 접근성 노드에 글자가 없는 게임·이미지·캔버스 화면에서도 화면 캡처로 글자 좌표를 찾는다.
 * - 네트워크 권한 없이 번들된 로컬 모델만 사용한다.
 * - 공개 메서드는 메인 스레드에서 호출한다. takeScreenshot 호출 간격(약 1초 제한)은 내부 큐로 지킨다.
 */
class PixelOcrHelper {

    private companion object {
        const val MIN_SCREENSHOT_INTERVAL_MS = 1050L
        const val MAX_PENDING_CAPTURES = 8
        const val CROP_WIDTH = 420
        const val CROP_HEIGHT = 220
    }

    @Volatile
    private var recognizer: TextRecognizer? = null
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 최근 takeScreenshot 시각. 메인 스레드에서만 읽고 쓴다. */
    private var lastScreenshotAtMs = 0L
    private val captureQueue = ArrayDeque<() -> Unit>()
    private var pumpScheduled = false

    @Volatile
    private var closed = false

    private fun recognizer(): TextRecognizer =
        recognizer ?: TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            .also { recognizer = it }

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
            val cropW = CROP_WIDTH.coerceAtMost(fullBitmap.width).coerceAtLeast(1)
            val cropH = CROP_HEIGHT.coerceAtMost(fullBitmap.height).coerceAtLeast(1)
            val left = (xPx.toInt() - cropW / 2).coerceIn(0, (fullBitmap.width - cropW).coerceAtLeast(0))
            val top = (yPx.toInt() - cropH / 2).coerceIn(0, (fullBitmap.height - cropH).coerceAtLeast(0))
            val cropped = try {
                // 전체 크기와 같은 영역을 요청하면 createBitmap이 원본과 같은 객체를 돌려줄 수 있다.
                if (cropW == fullBitmap.width && cropH == fullBitmap.height) {
                    fullBitmap
                } else {
                    Bitmap.createBitmap(fullBitmap, left, top, cropW, cropH)
                }
            } catch (_: Exception) {
                if (!fullBitmap.isRecycled) fullBitmap.recycle()
                mainHandler.post { onResult(null) }
                return@captureScreenSoftwareBitmap
            }
            if (cropped !== fullBitmap && !fullBitmap.isRecycled) fullBitmap.recycle()

            val localX = xPx - left
            val localY = yPx - top
            processBitmap(cropped) { result ->
                var bestText: String? = null
                var bestScore = Float.MAX_VALUE
                if (result != null) {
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
                }
                mainHandler.post { onResult(bestText) }
            }
        }
    }

    fun findTextCenterOnScreen(
        service: AccessibilityService,
        rawQuery: String,
        onResult: (Pair<Float, Float>?) -> Unit,
    ) {
        // 접근성 노드 매칭(ScreenTextMatcher)과 같은 구분자(쉼표·|·줄바꿈)를 쓴다.
        val queries = ScreenTextMatcher.parseQueries(rawQuery)
        if (queries.isEmpty()) {
            onResult(null)
            return
        }
        captureScreenSoftwareBitmap(service) { bitmap ->
            if (bitmap == null) {
                mainHandler.post { onResult(null) }
                return@captureScreenSoftwareBitmap
            }
            processBitmap(bitmap) { result ->
                var found: Pair<Float, Float>? = null
                if (result != null) {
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
                }
                mainHandler.post { onResult(found) }
            }
        }
    }

    /** ML Kit 처리가 끝나면(성공·실패·예외 모두) 비트맵을 한 번만 정리한다. */
    private fun processBitmap(bitmap: Bitmap, onText: (Text?) -> Unit) {
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer().process(image)
                .addOnCompleteListener(ocrExecutor) { task ->
                    try {
                        onText(if (task.isSuccessful) task.result else null)
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
        } catch (_: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            onText(null)
        }
    }

    private fun captureScreenSoftwareBitmap(
        service: AccessibilityService,
        onBitmap: (Bitmap?) -> Unit,
    ) {
        if (closed) {
            onBitmap(null)
            return
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { captureScreenSoftwareBitmap(service, onBitmap) }
            return
        }
        captureQueue.addLast { launchCapture(service, onBitmap) }
        while (captureQueue.size > MAX_PENDING_CAPTURES) captureQueue.removeFirst()
        pumpScreenshotQueue()
    }

    /**
     * 캡처 요청을 큐에 쌓고 Android 11~13의 takeScreenshot 간격 제한(약 1초)을 지켜 하나씩 실행한다.
     * 조건 대기 폴링처럼 짧은 간격으로 여러 요청이 와도 연속 호출로 실패하지 않는다.
     */
    private fun pumpScreenshotQueue() {
        if (closed || pumpScheduled || captureQueue.isEmpty()) return
        val elapsed = SystemClock.elapsedRealtime() - lastScreenshotAtMs
        val waitMs = if (lastScreenshotAtMs > 0L && elapsed < MIN_SCREENSHOT_INTERVAL_MS) {
            MIN_SCREENSHOT_INTERVAL_MS - elapsed
        } else {
            0L
        }
        if (waitMs > 0L) {
            pumpScheduled = true
            mainHandler.postDelayed({
                pumpScheduled = false
                pumpScreenshotQueue()
            }, waitMs)
            return
        }
        val task = captureQueue.removeFirst()
        lastScreenshotAtMs = SystemClock.elapsedRealtime()
        task()
        if (captureQueue.isNotEmpty()) pumpScreenshotQueue()
    }

    private fun launchCapture(service: AccessibilityService, onBitmap: (Bitmap?) -> Unit) {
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

    /** 서비스 해제 시 ML Kit 인식기와 실행기를 정리한다. */
    fun close() {
        closed = true
        captureQueue.clear()
        mainHandler.removeCallbacksAndMessages(null)
        val current = recognizer
        recognizer = null
        try {
            current?.close()
        } catch (_: Exception) {
        }
        ocrExecutor.shutdownNow()
    }
}
