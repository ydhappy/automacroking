package com.automacroking.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * S1 진입 화면:
 * - 실제 AccessibilityManager로 접근성 서비스 연결 상태를 확인한다.
 * - 연결되지 않았으면 제어바 열기(시작) 버튼을 비활성화하고 설정 화면 이동 안내를 표시한다.
 * - 오버레이는 사용자가 명시적으로 버튼을 눌렀을 때만 열린다(T01).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var btnSettings: Button
    private lateinit var btnToggleOverlay: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusView = findViewById(R.id.text_accessibility_status)
        btnSettings = findViewById(R.id.btn_accessibility_settings)
        btnToggleOverlay = findViewById(R.id.btn_toggle_overlay)

        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.text_version).text = getString(
            R.string.screen_version_value,
            packageInfo.versionName.orEmpty(),
            packageInfo.longVersionCode,
        )

        btnSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnToggleOverlay.setOnClickListener {
            val svc = AutoMacroAccessibilityService.instance ?: return@setOnClickListener
            if (svc.isOverlayShown()) {
                svc.hideControlBar()
            } else {
                svc.showControlBar()
            }
            refreshUi()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val connected = isServiceEnabled() && AutoMacroAccessibilityService.instance != null
        val reason = AutoMacroAccessibilityService.lastStopReason
        statusView.text = when {
            connected && !reason.isNullOrBlank() -> "접근성 연결됨 · 최근 알림: $reason"
            connected -> "접근성 서비스 연결됨 (플로팅 제어바 사용 가능)"
            else -> "접근성 서비스 미연결 — 아래 버튼으로 설정에서 '오토매크로킹'을 켜 주세요."
        }
        btnToggleOverlay.isEnabled = connected
        val shown = AutoMacroAccessibilityService.instance?.isOverlayShown() == true
        btnToggleOverlay.setText(
            if (shown) R.string.btn_toggle_overlay_close else R.string.btn_toggle_overlay_open,
        )
    }

    private fun isServiceEnabled(): Boolean {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val expectedId = "$packageName/${AutoMacroAccessibilityService::class.java.name}"
        return enabled.any { info ->
            val id = info.id ?: ""
            id == expectedId || id.endsWith("/.AutoMacroAccessibilityService")
        }
    }
}
