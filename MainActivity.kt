package com.onyx.myfriend

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ChatMessage(val text: String, val fromOnyx: Boolean)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        setContent { OnyxApp(onSpeak = { speak(it) }) }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("ru", "RU"))
            tts?.setSpeechRate(0.90f)
            tts?.setPitch(0.95f)
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "onyx_reply")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "onyx_reminders", "Напоминания Onyx", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Тёплые напоминания от цифрового образа Onyx" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnyxApp(onSpeak: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("onyx_settings", Context.MODE_PRIVATE) }
    var input by remember { mutableStateOf("") }
    var puppyMode by remember { mutableStateOf(prefs.getBoolean("puppy_mode", true)) }
    var backendUrl by remember { mutableStateOf(prefs.getString("backend_url", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val messages = remember {
        mutableStateListOf<ChatMessage>().apply {
            val saved = prefs.getString("chat_history", null)
            if (saved != null) {
                runCatching {
                    val arr = JSONArray(saved)
                    for (i in 0 until arr.length()) {
                        val item = arr.getJSONObject(i)
                        add(ChatMessage(item.getString("text"), item.getBoolean("fromOnyx")))
                    }
                }
            }
            if (isEmpty()) add(ChatMessage(
                "Привет! Я Onyx 🐾 Рад быть рядом. Хочешь поговорить или поиграем с моей палочкой?",
                true
            ))
        }
    }

    fun persistMessages() {
        val arr = JSONArray()
        messages.takeLast(150).forEach {
            arr.put(JSONObject().put("text", it.text).put("fromOnyx", it.fromOnyx))
        }
        prefs.edit().putString("chat_history", arr.toString()).apply()
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    suspend fun askOnyx(userText: String): String {
        val endpoint = backendUrl.trim().trimEnd('/')
        if (endpoint.isNotBlank()) {
            return runCatching {
                withContext(Dispatchers.IO) {
                    val connection = (URL("$endpoint/chat").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 15000
                        readTimeout = 30000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    try {
                        val payload = JSONObject()
                            .put("message", userText)
                            .put("mode", if (puppyMode) "puppy" else "adult")
                            .toString()
                        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        val code = connection.responseCode
                        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                        val body = stream.bufferedReader().use { it.readText() }
                        if (code !in 200..299) error("Сервер ответил: $code")
                        JSONObject(body).getString("reply")
                    } finally {
                        connection.disconnect()
                    }
                }
            }.getOrElse {
                "Я не смог подключиться к своему ИИ-серверу. Проверь адрес сервера и интернет. Но я всё равно рядом. ❤️"
            }
        }
        return localReply(userText)
    }

    // A small state queue keeps network work in Compose's coroutine scope.
    var pendingMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingMessage) {
        val text = pendingMessage ?: return@LaunchedEffect
        val answer = askOnyx(text)
        messages.add(ChatMessage(answer, true))
        persistMessages()
        pendingMessage = null
        busy = false
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF9B3F48),
            secondary = Color(0xFF75545A),
            background = Color(0xFFFFF8F5),
            surface = Color(0xFFFFF8F5)
        )
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Onyx — мой друг 🐾", fontWeight = FontWeight.Bold)
                            Text("Тёплый цифровой образ по твоим воспоминаниям", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                        }
                    },
                    actions = { TextButton(onClick = { showSettings = true }) { Text("Настройки") } }
                )
            },
            bottomBar = {
                Row(
                    Modifier.fillMaxWidth().background(Color.White).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Напиши Onyx…") },
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 3,
                        enabled = !busy
                    )
                    IconButton(onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажи что-нибудь Onyx")
                        }
                        runCatching { speechLauncher.launch(intent) }
                    }) { Icon(Icons.Default.Mic, contentDescription = "Говорить") }
                    IconButton(onClick = {
                        val text = input.trim()
                        if (text.isNotEmpty() && !busy) {
                            messages.add(ChatMessage(text, false))
                            input = ""
                            persistMessages()
                            pendingMessage = text
                            busy = true
                        }
                    }, enabled = !busy) {
                        Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Color(0xFF9B3F48))
                    }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF6E7E3))) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val photoRes = if (puppyMode) R.drawable.onyx_photo_1 else R.drawable.onyx_photo_4
                        Image(
                            painter = androidx.compose.ui.res.painterResource(photoRes),
                            contentDescription = if (puppyMode) "Onyx щенок" else "Onyx взрослый",
                            modifier = Modifier.size(132.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(if (puppyMode) "Onyx — щенок" else "Onyx — взрослый", fontWeight = FontWeight.Bold)
                        Text("Используются оригинальные фотографии", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = puppyMode, onClick = {
                                puppyMode = true
                                prefs.edit().putBoolean("puppy_mode", true).apply()
                            }, label = { Text("Щенок") })
                            FilterChip(selected = !puppyMode, onClick = {
                                puppyMode = false
                                prefs.edit().putBoolean("puppy_mode", false).apply()
                            }, label = { Text("Взрослый") })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Наш разговор", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages) { message ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (message.fromOnyx) Arrangement.Start else Arrangement.End
                        ) {
                            Card(
                                modifier = Modifier.widthIn(max = 310.dp),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (message.fromOnyx) Color(0xFFF2E8E5) else Color(0xFFE9EEF8)
                                )
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(if (message.fromOnyx) "Onyx 🐾" else "Ты", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                    Text(message.text)
                                    if (message.fromOnyx) {
                                        TextButton(onClick = { onSpeak(message.text) }, contentPadding = PaddingValues(0.dp)) {
                                            Text("🔊 Прослушать")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    if (backendUrl.isBlank()) "Локальный режим: ответы демонстрационные. Добавь адрес защищённого сервера в настройках для ИИ-диалога."
                    else "ИИ-сервер настроен. Это цифровой образ Onyx, созданный по воспоминаниям.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
            }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Настройки Onyx") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Адрес backend-сервера (без /chat):")
                    OutlinedTextField(
                        value = backendUrl,
                        onValueChange = { backendUrl = it },
                        placeholder = { Text("https://твой-сервер.example") },
                        singleLine = true
                    )
                    Text("Без адреса приложение работает в демонстрационном локальном режиме.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        scheduleDailyReminder(context)
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }) { Text("Включить ежедневное напоминание") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().putString("backend_url", backendUrl.trim()).apply()
                    showSettings = false
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Закрыть") } }
        )
    }
}

private fun localReply(text: String): String = when {
    text.contains("груст", true) || text.contains("плохо", true) || text.contains("одинок", true) ->
        "Я рядом. Давай немного побудем вместе. Можешь рассказать мне, что случилось. ❤️"
    text.contains("палоч", true) || text.contains("игр", true) ->
        "Ура! Я уже держу свою любимую палочку и жду, когда ты её заберёшь. Только попробуй догнать меня! 🐾"
    text.contains("привет", true) || text.contains("здравств", true) ->
        "Привет-привет! Я так рад тебя слышать. Как проходит твой день?"
    text.contains("скуч", true) ->
        "Я помню наши тихие минуты рядом. Давай сегодня тоже немного побудем вместе. ❤️"
    else -> "Я внимательно тебя слушаю. Расскажи мне ещё немного — мне важно быть рядом."
}

class DailyOnyxWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(applicationContext, "onyx_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Onyx — мой друг 🐾")
            .setContentText("Привет! Может, немного поболтаем сегодня? ❤️")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        manager.notify(onyxNotificationId, notification)
        return Result.success()
    }
}

private const val onyxNotificationId = 7301

private fun scheduleDailyReminder(context: Context) {
    val request = PeriodicWorkRequestBuilder<DailyOnyxWorker>(24, TimeUnit.HOURS)
        .setInitialDelay(24, TimeUnit.HOURS)
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "onyx_daily_reminder",
        ExistingPeriodicWorkPolicy.UPDATE,
        request
    )
}
