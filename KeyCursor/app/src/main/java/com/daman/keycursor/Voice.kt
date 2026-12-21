package com.daman.keycursor

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 음성 명령: 메뉴의 ‘음성 명령’ → 듣기 → 말한 순서대로 명령 실행.
 * "홈 스크린샷"처럼 이어서 말하면 둘 다 차례로 실행됨.
 */
class Voice(
    private val ctx: Context,
    private val say: (String) -> Unit,
    private val run: (List<Cmd>) -> Unit,
) {
    enum class Cmd { BACK, HOME, RECENTS, SHOT, NOTIF, QUICK, POWER, LOCK, VOL_UP, VOL_DOWN, SCROLL_DOWN, SCROLL_UP, CLICK, LONG, RECENTER }

    companion object {
        /** (낱말들, 명령) — 말한 문장에서 낱말이 나온 위치 순서대로 실행 */
        private val WORDS: List<Pair<List<String>, Cmd>> = listOf(
            listOf("뒤로", "이전", "백") to Cmd.BACK,
            listOf("홈", "처음 화면", "첫 화면") to Cmd.HOME,
            listOf("최근", "멀티태스킹", "앱 목록") to Cmd.RECENTS,
            listOf("스크린샷", "스크린 샷", "캡처", "캡쳐", "화면 저장") to Cmd.SHOT,
            listOf("알림") to Cmd.NOTIF,
            listOf("빠른 설정", "퀵 설정", "퀵패널", "설정창") to Cmd.QUICK,
            listOf("전원", "종료 메뉴", "파워") to Cmd.POWER,
            listOf("잠금", "화면 꺼", "화면 끄", "잠가") to Cmd.LOCK,
            listOf("볼륨 올", "볼륨 크", "소리 크", "소리 올", "볼륨 업") to Cmd.VOL_UP,
            listOf("볼륨 내", "볼륨 작", "소리 작", "소리 줄", "볼륨 다운") to Cmd.VOL_DOWN,
            listOf("아래로", "내려", "스크롤") to Cmd.SCROLL_DOWN,
            listOf("위로", "올려") to Cmd.SCROLL_UP,
            listOf("길게") to Cmd.LONG,
            listOf("클릭", "눌러", "탭", "선택") to Cmd.CLICK,
            listOf("기준", "가운데", "중앙", "영점") to Cmd.RECENTER,
        )

        /** 문장 → 명령 목록 (말한 순서). 같은 낱말은 한 번만 */
        fun parse(text: String): List<Cmd> {
            val t = text.lowercase().replace(Regex("\\s+"), " ")
            val hits = ArrayList<Pair<Int, Cmd>>()
            for ((words, cmd) in WORDS) {
                var best = -1
                for (w in words) { val i = t.indexOf(w); if (i >= 0 && (best < 0 || i < best)) best = i }
                if (best >= 0) hits.add(best to cmd)
            }
            // "볼륨 올려"는 '올려'(위로 스크롤)도 걸리므로, 볼륨 명령이 있으면 스크롤 낱말은 뺌
            val vol = hits.any { it.second == Cmd.VOL_UP || it.second == Cmd.VOL_DOWN }
            return hits.filter { !(vol && (it.second == Cmd.SCROLL_UP || it.second == Cmd.SCROLL_DOWN)) }
                .sortedBy { it.first }.map { it.second }
        }
    }

    private var rec: SpeechRecognizer? = null

    fun hasPermission() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** 메인 스레드에서 */
    fun start() {
        if (!hasPermission()) { say("마이크 권한 필요 — 키커서 앱에서 ‘마이크 허용’"); return }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { say("이 폰에 음성 인식이 없어요"); return }
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { say("🎤 듣는 중… (예: 홈 스크린샷)") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { say("🎤 $it") }
            }
            override fun onError(e: Int) {
                say(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "못 들었어요" else "음성 인식 오류 ($e)")
                stop()
            }
            override fun onResults(b: Bundle?) {
                val all = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: emptyList()
                // 후보 중 명령이 들어 있는 첫 문장을 씀
                val text = all.firstOrNull { parse(it).isNotEmpty() } ?: all.firstOrNull() ?: ""
                val cmds = parse(text)
                if (cmds.isEmpty()) say("‘$text’ — 알아듣는 명령이 없어요") else { say("‘$text’"); run(cmds) }
                stop()
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
        try { r.startListening(i) } catch (e: Throwable) { say("음성 인식을 시작하지 못했어요"); stop() }
    }

    fun stop() {
        rec?.let { try { it.cancel(); it.destroy() } catch (_: Throwable) {} }
        rec = null
    }
}
