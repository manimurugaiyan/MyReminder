package com.example.myreminder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Mutes the recognizer's start/stop beeps, as the in-app mic does. */
private object BeepMuter {
    private val muted = mutableListOf<Int>()
    private val handler = Handler(Looper.getMainLooper())
    private var audio: AudioManager? = null
    private val restore = Runnable {
        muted.forEach { runCatching { audio?.adjustStreamVolume(it, AudioManager.ADJUST_UNMUTE, 0) } }
        muted.clear()
    }

    fun mute(context: Context) {
        handler.removeCallbacks(restore)
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio = am
        listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM).forEach {
            runCatching {
                if (!am.isStreamMute(it)) {
                    am.adjustStreamVolume(it, AudioManager.ADJUST_MUTE, 0)
                    muted.add(it)
                }
            }
        }
    }

    // Delayed so the closing beep is covered; runs even after the popup has closed.
    fun restoreLater() {
        handler.removeCallbacks(restore)
        handler.postDelayed(restore, 4_000L)
    }
}

/** Listens without Google's full-screen window and shows the words as they arrive. */
@Composable
fun SilentListening(onText: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var heard by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Listening…") }
    var attempt by remember { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) granted = true else onCancel()
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.RECORD_AUDIO) }

    if (granted) DisposableEffect(attempt) {
        BeepMuter.mute(context)
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        fun first(results: Bundle?) =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                BeepMuter.restoreLater()
                val text = first(results)
                if (text.isNotEmpty()) onText(text) else status = "Didn't catch that."
            }
            override fun onError(error: Int) {
                BeepMuter.restoreLater()
                status = "Didn't catch that."
            }
            override fun onPartialResults(partialResults: Bundle?) {
                first(partialResults).let { if (it.isNotEmpty()) heard = it }
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status = "Processing…" }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
        runCatching { recognizer.startListening(intent) }.onFailure { status = "Voice input is not available." }
        onDispose {
            runCatching { recognizer.destroy() }
            BeepMuter.restoreLater()
        }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(status) },
        text = { Text(heard.ifEmpty { "e.g. Buy milk from Walmart" }) },
        confirmButton = {
            TextButton(onClick = { heard = ""; status = "Listening…"; attempt++ }) { Text("Try again") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
