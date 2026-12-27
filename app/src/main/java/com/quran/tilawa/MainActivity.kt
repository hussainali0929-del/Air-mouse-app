package com.quran.tilawa

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.*
import android.speech.*
import android.text.*
import android.text.style.*
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private lateinit var surahs: List<List<String>>
    private lateinit var view: TextView
    private lateinit var scroll: ScrollView
    private lateinit var mic: Button
    private var words = listOf<String>()
    private var spans = listOf<IntRange>()
    private var text = ""
    private var pos = 0
    private var heardUsed = 0
    private val skipped = mutableSetOf<Int>()
    private var listening = false
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        surahs = assets.open("quran.txt").bufferedReader().readLines().map { it.split("|") }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
        }
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, surahs.map { it[0] })
        view = TextView(this).apply {
            textSize = 32f
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            setLineSpacing(0f, 1.5f)
            setPadding(32, 48, 32, 300)
        }
        scroll = ScrollView(this).apply { addView(view) }
        mic = Button(this).apply { text = "ابدأ التلاوة"; setOnClickListener { toggle() } }
        root.addView(spinner)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(mic)
        setContentView(root)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = load(i)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun load(i: Int) {
        stop()
        val w = mutableListOf<String>()
        val r = mutableListOf<IntRange>()
        val sb = StringBuilder()
        surahs[i].drop(1).forEachIndexed { n, aya ->
            aya.split(" ").filter { norm(it).isNotEmpty() }.forEach {
                r.add(sb.length until sb.length + it.length)
                w.add(norm(it))
                sb.append(it).append(' ')
            }
            sb.append("﴿${n + 1}﴾ ")
        }
        words = w; spans = r; text = sb.toString(); pos = 0; skipped.clear()
        render()
    }

    private fun norm(s: String) = s
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640\\u06D6-\\u06ED]"), "")
        .replace(Regex("[أإآٱ]"), "ا")
        .replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي')
        .filter { it in 'ء'..'ي' }

    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        if (minOf(a.length, b.length) < 3) return false
        var d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val n = IntArray(b.length + 1)
            n[0] = i
            for (j in 1..b.length) n[j] = minOf(n[j - 1] + 1, d[j] + 1, d[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            d = n
        }
        return d[b.length] <= 1
    }

    private fun follow(results: Bundle?) {
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()?.split(" ")?.map { norm(it) }?.filter { it.isNotEmpty() } ?: return
        while (heardUsed < heard.size && pos < words.size) {
            val h = heard[heardUsed++]
            val hit = (pos until minOf(pos + 3, words.size)).firstOrNull { same(words[it], h) } ?: continue
            for (k in pos until hit) skipped.add(k)
            pos = hit + 1
        }
        render()
        if (pos >= words.size) stop()
    }

    private fun render() {
        val s = SpannableString(text)
        s.setSpan(ForegroundColorSpan(Color.rgb(90, 90, 90)), 0, s.length, 0)
        spans.forEachIndexed { i, r ->
            if (i < pos) s.setSpan(ForegroundColorSpan(if (i in skipped) Color.rgb(255, 110, 110) else Color.WHITE), r.first, r.last + 1, 0)
            if (i == pos) {
                s.setSpan(BackgroundColorSpan(Color.rgb(50, 50, 80)), r.first, r.last + 1, 0)
                s.setSpan(ForegroundColorSpan(Color.WHITE), r.first, r.last + 1, 0)
            }
        }
        view.text = s
        view.post {
            val layout = view.layout ?: return@post
            if (spans.isEmpty()) return@post
            val line = layout.getLineForOffset(spans[minOf(pos, spans.size - 1)].first)
            scroll.smoothScrollTo(0, layout.getLineTop(line) - scroll.height / 3)
        }
    }

    private fun toggle() {
        if (listening) return stop()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "ثبّت أو فعّل تطبيق Google للتعرف على الصوت", Toast.LENGTH_LONG).show()
            return
        }
        if (pos >= words.size) { pos = 0; skipped.clear(); render() }
        listening = true
        mic.text = "إيقاف"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        listen()
    }

    private fun listen() {
        if (!listening) return
        recognizer?.destroy()
        heardUsed = 0
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(p: Bundle?) = follow(p)
                override fun onResults(r: Bundle?) { follow(r); restart() }
                override fun onError(e: Int) {
                    if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) restart()
                    else { Toast.makeText(this@MainActivity, "خطأ في التعرف: $e", Toast.LENGTH_LONG).show(); stop() }
                }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }

    private fun restart() { handler.postDelayed({ listen() }, 150) }

    private fun stop() {
        listening = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        mic.text = "ابدأ التلاوة"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() { super.onStop(); stop() }
}
