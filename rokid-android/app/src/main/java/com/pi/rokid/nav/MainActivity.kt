package com.pi.rokid.nav

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pi.rokid.nav.api.RetrofitFactory
import com.pi.rokid.nav.voice.AndroidMediaRecorderPorts
import com.pi.rokid.nav.voice.VoiceNavSession
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var logView: TextView
    private lateinit var ports: AndroidMediaRecorderPorts
    private var navSession: VoiceNavSession? = null
    private var lastBaseUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        logView = findViewById(R.id.log)
        ports = AndroidMediaRecorderPorts(this)
        val baseUrl = findViewById<EditText>(R.id.baseUrl)
        findViewById<Button>(R.id.btnIntro).setOnClickListener {
            ensureMic {
                ports.speak(
                    "歡迎使用語音導航。當前為視障者專用模式。請說「開始」啟動導航，或說「結束」離開。",
                )
                appendLog("已播報開場（請確認已填後端網址）。")
            }
        }
        findViewById<Button>(R.id.btnRecord).setOnClickListener {
            ensureMic {
                val url = baseUrl.text.toString().trim()
                if (url.isEmpty() || !url.startsWith("http")) {
                    Toast.makeText(this, "請輸入有效的 https 後端網址", Toast.LENGTH_LONG).show()
                    return@ensureMic
                }
                if (url != lastBaseUrl) {
                    lastBaseUrl = url
                    navSession = VoiceNavSession(RetrofitFactory.create(url), ports)
                }
                val session = navSession!!
                lifecycleScope.launch {
                    appendLog("錄音 4 秒…")
                    val audio = ports.recordChunkSeconds(4f)
                    appendLog("辨識與對話中…")
                    val done = session.onRecordedAudio(audio)
                    appendLog(if (done) "流程已結束" else "一輪完成，可再按鈕錄下一句")
                }
            }
        }
    }

    private fun appendLog(line: String) {
        runOnUiThread {
            logView.append(line + "\n")
        }
    }

    private fun ensureMic(block: () -> Unit) {
        val ok = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) {
            block()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            pendingAfterMic = block
        }
    }

    private var pendingAfterMic: (() -> Unit)? = null

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            pendingAfterMic?.invoke()
            pendingAfterMic = null
        }
    }

    companion object {
        private const val REQ_MIC = 1001
    }
}
