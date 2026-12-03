package com.example.android_project.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.android_project.BuildConfig
import com.example.android_project.data.RetrofitClient
import com.example.android_project.util.Msg
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * 새 업데이트 안내. 앱이 켜질 때 서버(api/app/version)에 최신 버전을 묻고,
 * 이 앱의 versionCode 보다 높으면 팝업으로 알린다. [받으러 가기]는 APK가 있는 드라이브 폴더를 연다.
 *  - 앱을 켤 때마다 한 번만 확인한다. ([나중에]를 눌러도 다음에 앱을 켜면 다시 알려 준다.)
 *  - 서버에 연결되지 않으면 조용히 넘어가고, 화면에 다시 돌아올 때 또 확인한다.
 */
object UpdateChecker {

    private var checked = false  // 이번에 앱을 켠 뒤 확인을 마쳤다
    private var running = false

    fun check(activity: AppCompatActivity) {
        if (checked || running) return
        running = true
        activity.lifecycleScope.launch {
            val latest = try {
                val response = RetrofitClient.appApiService.latest()
                if (!response.isSuccessful) return@launch
                response.body()?.getAsJsonObject("latest") ?: return@launch
            } catch (e: Exception) {
                return@launch  // 연결 실패: 다음에 다시 확인한다
            } finally {
                running = false
            }
            checked = true
            val code = latest.get("versionCode")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
            if (code <= BuildConfig.VERSION_CODE) return@launch
            if (activity.isFinishing || activity.isDestroyed) return@launch

            val name = latest.get("versionName")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val notes = latest.getAsJsonArray("notes")?.mapNotNull { n -> n.takeIf { it.isJsonPrimitive }?.asString }.orEmpty()
            val url = latest.get("downloadUrl")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

            val message = buildString {
                append("룸메이드 ${name.ifEmpty { "새 버전" }}이 나왔어요. (지금 ${BuildConfig.VERSION_NAME})")
                if (notes.isNotEmpty()) {
                    append("\n\n")
                    append(notes.joinToString("\n") { "• $it" })
                }
                append("\n\n새 APK를 받아 설치하면 로그인과 지금까지의 내용은 그대로 남아요.")
            }

            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle("새 업데이트가 있어요")
                .setMessage(message)
                .setNegativeButton("나중에", null)
            if (url.startsWith("https://")) {
                dialog.setPositiveButton("받으러 가기") { _, _ ->
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: ActivityNotFoundException) {
                        Msg.show(activity, "주소를 열 수 있는 앱이 없어요.")
                    }
                }
            }
            dialog.show()
        }
    }
}
