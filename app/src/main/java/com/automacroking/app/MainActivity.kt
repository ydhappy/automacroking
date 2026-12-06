package com.automacroking.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * S1/S2 진입 화면:
 * - 실제 AccessibilityManager로 접근성 서비스 연결 상태를 확인한다.
 * - 미연결 상태로 앱이 처음 열리면 자동으로 접근성 설정 화면을 띄워 권한을 요청한다.
 * - 설정에서 돌아왔을 때도 미연결이면 Android 13+ 제한된 설정 허용 안내 다이얼로그를 표시한다.
 * - 오버레이는 사용자가 명시적으로 버튼을 눌렀을 때만 열린다(T01).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var permissionGuideLayout: LinearLayout
    private lateinit var btnAppDetails: Button
    private lateinit var btnSettings: Button
    private lateinit var btnToggleOverlay: Button

    private var autoPromptedInSession = false
    private var waitingReturnFromSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusView = findViewById(R.id.text_accessibility_status)
        permissionGuideLayout = findViewById(R.id.layout_permission_guide)
        btnAppDetails = findViewById(R.id.btn_app_details)
        btnSettings = findViewById(R.id.btn_accessibility_settings)
        btnToggleOverlay = findViewById(R.id.btn_toggle_overlay)

        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.text_version).text = getString(
            R.string.screen_version_value,
            packageInfo.versionName.orEmpty(),
            packageInfo.longVersionCode,
        )

        btnAppDetails.setOnClickListener {
            openAppDetailsSettings()
        }

        btnSettings.setOnClickListener {
            openAccessibilitySettings()
        }

        val prefs = getSharedPreferences("automacroking_s1_prefs", MODE_PRIVATE)
        val editTargetText = findViewById<EditText>(R.id.edit_target_text)
        editTargetText.setText(prefs.getString(AutoMacroAccessibilityService.KEY_TARGET_TEXT, "확인"))
        findViewById<Button>(R.id.btn_save_target_text).setOnClickListener {
            val saved = editTargetText.text.toString().trim().ifEmpty { "확인" }
            prefs.edit().putString(AutoMacroAccessibilityService.KEY_TARGET_TEXT, saved).apply()
            editTargetText.setText(saved)
            Toast.makeText(this, "조건 글자 '$saved' 저장됨", Toast.LENGTH_SHORT).show()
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
        maybeAutoRequestAccessibility()
    }

    private fun maybeAutoRequestAccessibility() {
        if (isServiceEnabled()) {
            waitingReturnFromSettings = false
            return
        }
        if (waitingReturnFromSettings) {
            waitingReturnFromSettings = false
            showRestrictedSettingsGuide()
            return
        }
        if (!autoPromptedInSession) {
            autoPromptedInSession = true
            if (isLikelySideloadedOnAndroid13Plus()) {
                showRestrictedSettingsGuide()
            } else {
                openAccessibilitySettings()
            }
        }
    }

    private fun isLikelySideloadedOnAndroid13Plus(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return try {
            val installer = packageManager.getInstallSourceInfo(packageName).installingPackageName
            installer != "com.android.vending"
        } catch (_: Exception) {
            true
        }
    }

    private fun openAccessibilitySettings() {
        waitingReturnFromSettings = true
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun showRestrictedSettingsGuide() {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_restricted_title)
            .setMessage(R.string.dialog_restricted_msg)
            .setPositiveButton(R.string.dialog_btn_app_info) { _, _ ->
                openAppDetailsSettings()
            }
            .setNeutralButton(R.string.dialog_btn_retry_accessibility) { _, _ ->
                openAccessibilitySettings()
            }
            .setNegativeButton(R.string.dialog_btn_close, null)
            .show()
    }

    private fun refreshUi() {
        val connected = isServiceEnabled() && AutoMacroAccessibilityService.instance != null
        val reason = AutoMacroAccessibilityService.lastStopReason
        statusView.text = when {
            connected && !reason.isNullOrBlank() -> "접근성 연결됨 · 최근 알림: $reason"
            connected -> "접근성 서비스 연결됨 (플로팅 제어바 사용 가능)"
            else -> "접근성 서비스 미연결 — 아래 1단계·2단계 순서대로 허용해 주세요."
        }
        permissionGuideLayout.visibility = if (connected) View.GONE else View.VISIBLE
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
