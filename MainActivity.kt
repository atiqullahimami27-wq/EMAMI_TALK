package com.emami.talk

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.*
import java.io.*
import java.net.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val bg = Color.rgb(8, 10, 25)
    private val panel = Color.rgb(19, 23, 48)
    private val cyan = Color.rgb(0, 235, 220)
    private val purple = Color.rgb(164, 85, 255)
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private val peers = CopyOnWriteArrayList<DataOutputStream>()
    private var transmitting = false
    private var audioThread: Thread? = null
    private var status: TextView? = null
    private var mode: String = "solo"
    private var groupName = "گروه EMAMI"
    private var micMuted = true
    private var wifiLock: WifiManager.MulticastLock? = null
    private val sampleRate = 16000

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
        buildHome()
    }

    private fun buildHome() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 24)
            setBackgroundColor(bg); gravity = Gravity.CENTER_HORIZONTAL
        }
        val title = TextView(this).apply {
            text = "EMAMI  TALK"; textSize = 30f; setTextColor(cyan); gravity = Gravity.CENTER
            letterSpacing = .12f
        }
        layout.addView(title, LinearLayout.LayoutParams(-1, 70))
        val sub = TextView(this).apply {
            text = "LOCAL VOICE  •  PRIVATE NETWORK"; textSize = 11f
            setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
        }
        layout.addView(sub, LinearLayout.LayoutParams(-1, 34))
        val glow = TextView(this).apply {
            text = "◉"; textSize = 58f; gravity = Gravity.CENTER; setTextColor(purple)
        }
        layout.addView(glow, LinearLayout.LayoutParams(-1, 100))
        val solo = neonButton("🎙  گفتگوی تنهایی")
        solo.setOnClickListener { mode = "solo"; showTalk("گفتگوی تنهایی") }
        layout.addView(solo, lp())
        val host = neonButton("＋  ساخت گروه / میزبان")
        host.setOnClickListener { mode = "host"; askGroupName() }
        layout.addView(host, lp())
        val join = neonButton("⌕  پیوستن به گروه")
        join.setOnClickListener { mode = "join"; discoverAndJoin() }
        layout.addView(join, lp())
        val info = TextView(this).apply {
            text = "بدون اینترنت • اتصال از طریق هات‌اسپات محلی\nسازنده: EMAMI  |  EMAMI TALK"
            setTextColor(Color.GRAY); gravity = Gravity.CENTER; textSize = 12f
        }
        layout.addView(info, LinearLayout.LayoutParams(-1, 90))
        setContentView(layout)
    }

    private fun lp() = LinearLayout.LayoutParams(-1, 58).apply { setMargins(0, 10, 0, 10) }
    private fun neonButton(label: String) = Button(this).apply {
        text = label; textSize = 15f; setTextColor(Color.WHITE)
        setBackgroundColor(panel); isAllCaps = false
    }

    private fun askGroupName() {
        val input = EditText(this).apply { setText("گروه EMAMI"); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        AlertDialog.Builder(this).setTitle("نام گروه").setView(input)
            .setPositiveButton("ساخت گروه") { _, _ ->
                groupName = input.text.toString().ifBlank { "گروه EMAMI" }
                startHost(); showTalk(groupName)
            }.setNegativeButton("لغو", null).show()
    }

    private fun showTalk(name: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(22, 25, 22, 20); setBackgroundColor(bg)
        }
        val top = TextView(this).apply {
            text = "EMAMI  TALK\n$name"; textSize = 23f; setTextColor(cyan); gravity = Gravity.CENTER
        }
        root.addView(top, LinearLayout.LayoutParams(-1, 90))
        status = TextView(this).apply {
            text = when(mode) {
                "solo" -> "حالت تنهایی — فقط تست میکروفون و صدا"
                "host" -> "در حال آماده‌سازی گروه محلی..."
                else -> "در انتظار اتصال..."
            }
            setTextColor(Color.LTGRAY); gravity = Gravity.CENTER; textSize = 13f
        }
        root.addView(status, LinearLayout.LayoutParams(-1, 60))
        val mic = Button(this).apply {
            text = "●  میکروفون بسته است  |  برای صحبت نگه‌دار"
            textSize = 14f; setTextColor(Color.WHITE); setBackgroundColor(purple); isAllCaps = false
            setOnTouchListener { _, event ->
                when(event.action) {
                    MotionEvent.ACTION_DOWN -> { micMuted = false; startTalking(); text = "●  در حال ارسال صدا..."; true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { micMuted = true; stopTalking(); text = "●  میکروفون بسته است  |  برای صحبت نگه‌دار"; true }
                    else -> true
                }
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(-1, 76).apply { setMargins(0, 18, 0, 14) })
        val mute = neonButton("میکروفون باز / بسته")
        mute.setOnClickListener {
            micMuted = !micMuted
            status?.text = if (micMuted) "میکروفون بسته شد" else "میکروفون باز شد؛ دکمه صحبت را نگه‌دار"
        }
        root.addView(mute, lp())
        val leave = neonButton("بازگشت و قطع اتصال")
        leave.setOnClickListener { stopTalking(); closeNetwork(); buildHome() }
        root.addView(leave, lp())
        val footer = TextView(this).apply {
            text = "EMAMI • سازنده برنامه"; setTextColor(Color.GRAY); gravity = Gravity.CENTER
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, 60))
        setContentView(root)
    }

    private fun startHost() {
        thread {
            try {
                server = ServerSocket(45454)
                runOnUiThread { status?.text = "گروه فعال است؛ هات‌اسپات را روشن کنید. پورت 45454" }
                while (!server!!.isClosed) {
                    val s = server!!.accept()
                    val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                    peers.add(out)
                    thread {
                        try {
                            val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                            while (!s.isClosed) {
                                val n = input.readInt()
                                if (n in 1..4096) {
                                    val bytes = ByteArray(n); input.readFully(bytes)
                                    peers.forEach { p -> try { synchronized(p) { p.writeInt(n); p.write(bytes); p.flush() } } catch (_: Exception) {} }
                                }
                            }
                        } catch (_: Exception) { peers.remove(out); try { s.close() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) { runOnUiThread { status?.text = "خطای شبکه: ${e.message}" } }
        }
    }

    private fun discoverAndJoin() {
        val ip = EditText(this).apply { hint = "IP گوشی میزبان (مثلاً 192.168.43.1)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        AlertDialog.Builder(this).setTitle("اتصال به گروه").setMessage("گوشی میزبان باید هات‌اسپات را روشن کرده باشد. IP میزبان را وارد کنید.")
            .setView(ip).setPositiveButton("اتصال") { _, _ ->
                thread {
                    try {
                        val s = Socket(); s.connect(InetSocketAddress(ip.text.toString().trim(), 45454), 6000)
                        socket = s
                        runOnUiThread { status?.text = "وصل شدی به گروه محلی" }
                        listenClient(s)
                    } catch (e: Exception) { runOnUiThread { status?.text = "اتصال ناموفق: ${e.message}" } }
                }
            }.setNegativeButton("لغو", null).show()
        showTalk("پیوستن به گروه")
    }

    private fun listenClient(s: Socket) {
        thread {
            try {
                val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                while (!s.isClosed) {
                    val n = input.readInt()
                    if (n in 1..4096) {
                        val b = ByteArray(n); input.readFully(b)
                        playAudio(b)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun startTalking() {
        if (mode == "solo") { status?.text = "میکروفون فعال است (حالت آزمایشی محلی)"; return }
        if (audioThread?.isAlive == true) return
        audioThread = thread {
            try {
                val min = android.media.AudioRecord.getMinBufferSize(sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                val rec = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 2048))
                val buffer = ByteArray(2048); rec.startRecording()
                while (!micMuted) {
                    val count = rec.read(buffer, 0, buffer.size)
                    if (count > 0) sendAudio(buffer.copyOf(count))
                }
                rec.stop(); rec.release()
            } catch (e: Exception) { runOnUiThread { status?.text = "میکروفون: ${e.message}" } }
        }
    }

    private fun sendAudio(bytes: ByteArray) {
        try {
            if (mode == "host") peers.forEach { synchronized(it) { it.writeInt(bytes.size); it.write(bytes); it.flush() } }
            else socket?.let { s ->
                val out = DataOutputStream(s.getOutputStream())
                synchronized(out) { out.writeInt(bytes.size); out.write(bytes); out.flush() }
            }
        } catch (_: Exception) {}
    }

    private fun playAudio(bytes: ByteArray) {
        try {
            val min = android.media.AudioTrack.getMinBufferSize(sampleRate,
                android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
            val track = android.media.AudioTrack(android.media.AudioManager.STREAM_VOICE_CALL, sampleRate,
                android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, bytes.size), android.media.AudioTrack.MODE_STREAM)
            track.play(); track.write(bytes, 0, bytes.size); track.stop(); track.release()
        } catch (_: Exception) {}
    }

    private fun stopTalking() { micMuted = true }
    private fun closeNetwork() {
        try { server?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        peers.clear()
    }
    override fun onDestroy() { stopTalking(); closeNetwork(); super.onDestroy() }
}
