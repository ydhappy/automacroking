package com.automacroking.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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
import com.automacroking.core.macro.MacroLibrary
import com.automacroking.core.macro.MacroLibraryCodec
import com.automacroking.core.macro.MacroScript

/**
 * S1/S2 진입 화면:
 * - 실제 AccessibilityManager로 접근성 서비스 연결 상태를 확인한다.
 * - 미연결 상태로 앱이 처음 열리면 자동으로 접근성 설정 화면을 띄워 권한을 요청한다.
 * - 설정에서 돌아왔을 때도 미연결이면 Android 13+ 제한된 설정 허용 안내 다이얼로그를 표시한다.
 * - 오버레이는 사용자가 명시적으로 버튼을 눌렀을 때만 열린다(T01).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var activeMacroView: TextView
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
        activeMacroView = findViewById(R.id.text_active_macro)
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
                maybeRequestBatteryOptimizationExemption()
                svc.showControlBar()
            }
            refreshUi()
        }

        findViewById<Button>(R.id.btn_macro_library).setOnClickListener {
            showMacroLibraryDialog()
        }
        findViewById<Button>(R.id.btn_macro_backup).setOnClickListener {
            showBackupDialog()
        }
        findViewById<Button>(R.id.btn_run_logs).setOnClickListener {
            showRunLogsDialog()
        }
    }

    private fun maybeRequestBatteryOptimizationExemption() {
        val prefs = getSharedPreferences("automacroking_s1_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("battery_prompted", false)) return
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        prefs.edit().putBoolean("battery_prompted", true).apply()
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (_: Exception) {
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
        val lib = loadOrCreateLibrary()
        val active = lib.scripts.firstOrNull { it.id == lib.activeId } ?: lib.scripts.first()
        activeMacroView.text = "활성 매크로: ${active.name} (${active.steps.size}스텝 · 총 ${lib.scripts.size}개)"
    }

    private fun loadOrCreateLibrary(): MacroLibrary {
        val prefs = getSharedPreferences(AutoMacroAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        val raw = prefs.getString(AutoMacroAccessibilityService.KEY_LIBRARY, "") ?: ""
        return MacroLibraryCodec.deserialize(raw, enforceImportLimits = false) ?: MacroLibrary(
            schemaVersion = 1,
            activeId = "default",
            scripts = listOf(MacroScript(id = "default", name = "기본 매크로", steps = emptyList(), repeatCount = 1)),
        )
    }

    private fun saveLibrary(lib: MacroLibrary) {
        getSharedPreferences(AutoMacroAccessibilityService.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(AutoMacroAccessibilityService.KEY_LIBRARY, MacroLibraryCodec.serialize(lib))
            .apply()
        AutoMacroAccessibilityService.instance?.reloadActiveLibrary()
        refreshUi()
    }

    private fun showMacroLibraryDialog() {
        val lib = loadOrCreateLibrary()
        val names = lib.scripts.map {
            val mark = if (it.id == lib.activeId) "✓ " else ""
            "$mark${it.name} (${it.steps.size}스텝)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("매크로 프로필 목록")
            .setItems(names) { _, which ->
                val chosen = lib.scripts[which]
                saveLibrary(lib.copy(activeId = chosen.id))
                Toast.makeText(this, "'${chosen.name}' 선택됨", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("새 매크로") { _, _ ->
                if (lib.scripts.size >= MacroLibraryCodec.MAX_SCRIPTS) {
                    Toast.makeText(this, "매크로는 최대 ${MacroLibraryCodec.MAX_SCRIPTS}개까지 만들 수 있습니다.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val input = EditText(this).apply { hint = "예: 출근 자동화" }
                AlertDialog.Builder(this)
                    .setTitle("새 매크로 만들기")
                    .setView(input)
                    .setPositiveButton("생성") { _, _ ->
                        val title = input.text.toString().trim().ifEmpty { "매크로 ${lib.scripts.size + 1}" }
                        val newId = "m_${System.currentTimeMillis()}"
                        val created = MacroScript(id = newId, name = title, steps = emptyList(), repeatCount = 1)
                        saveLibrary(lib.copy(activeId = newId, scripts = lib.scripts + created))
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
            .setNeutralButton("현재 삭제") { _, _ ->
                if (lib.scripts.size <= 1) {
                    Toast.makeText(this, "마지막 매크로는 삭제할 수 없습니다.", Toast.LENGTH_SHORT).show()
                } else {
                    val remaining = lib.scripts.filterNot { it.id == lib.activeId }
                    saveLibrary(lib.copy(activeId = remaining.first().id, scripts = remaining))
                }
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun showBackupDialog() {
        val lib = loadOrCreateLibrary()
        val json = MacroLibraryCodec.serialize(lib)
        val input = EditText(this).apply {
            setText(json)
            maxLines = 6
        }
        AlertDialog.Builder(this)
            .setTitle("매크로 백업 / JSON 가져오기")
            .setMessage("내보내기: 복사 버튼 · 복원: JSON 붙여넣기 후 가져오기 (가져온 직후 자동 실행 안 됨)")
            .setView(input)
            .setPositiveButton("JSON 가져오기") { _, _ ->
                val parsed = MacroLibraryCodec.deserialize(input.text.toString())
                if (parsed == null) {
                    Toast.makeText(this, "잘못된 형식 또는 크기 초과로 차단되었습니다.", Toast.LENGTH_SHORT).show()
                } else {
                    saveLibrary(parsed)
                    Toast.makeText(this, "${parsed.scripts.size}개 매크로 복원 완료", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("복사") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("automacroking_backup", json))
                Toast.makeText(this, "백업 JSON을 클립보드에 복사했습니다.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun showRunLogsDialog() {
        val logs = AutoMacroAccessibilityService.instance?.logsSnapshot().orEmpty()
        val body = if (logs.isEmpty()) {
            "아직 실행 기록이 없습니다."
        } else {
            logs.takeLast(30).reversed().joinToString("\n") {
                "#${it.pointId} [${it.result.name}] ${it.note}"
            }
        }
        AlertDialog.Builder(this)
            .setTitle("최근 실행 로그 (최대 30건)")
            .setMessage(body)
            .setPositiveButton("닫기", null)
            .show()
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
