package com.automacroking.app

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 앱 진입 화면.
 *
 * S0 단계에서는 빌드가 실제로 동작하는 앱에 담기는 최소 정보만 보여 준다.
 * 매크로 편집·실행 UI는 S1 이후에 실제 엔진과 함께 추가하며, 동작하지 않는 버튼이나
 * 예제 화면을 미리 넣지 않는다.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.text_version).text = getString(
            R.string.screen_version_value,
            packageInfo.versionName.orEmpty(),
            packageInfo.longVersionCode,
        )
    }
}
