package com.example.myquizapp

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.syntax.Prism4jThemeDarkula
import io.noties.markwon.syntax.SyntaxHighlightPlugin
import io.noties.prism4j.Prism4j
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class QaPair(
    val question: String,
    val answer: String
)

private data class SectionInfo(
    val name: String,
    val total: Int,
    val hash: String
)

class MainActivity : AppCompatActivity() {

    private companion object {
        const val KEY_QUESTION = "question"
        const val KEY_ANSWER = "answer"
        const val KEY_IS_ANSWER_SHOWN = "isAnswerShown"

        const val DECK_PREFS = "deck"
        const val KEY_DECK_ORDER = "deckOrder"
        const val KEY_DECK_INDEX = "deckIndex"
        const val KEY_DECK_CURRENT = "deckCurrentQuestion"
        const val KEY_LAST_UPDATED = "lastUpdatedMillis"
        const val KEY_CURRENT_SECTION = "currentSection"
        const val KEY_SECTIONS = "knownSections"
        const val KEY_SECTION_HASH = "sectionHash"

        const val BASE_URL = "https://interviewasker.usachborodach.ru"
        const val API_SECTIONS = "$BASE_URL/api/sections"
        const val DEFAULT_SECTION = "kubernetes"

        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 15_000
    }

    private lateinit var qaPairs: List<QaPair>

    // «Колода»: перемешанный список вопросов текущего круга.
    // Проход по кругу гарантирует, что внутри круга вопросов нет.
    private var deck: List<QaPair> = emptyList()
    private var deckIndex = 0

    // Список разделов с сервера (последний успешный /api/sections)
    private var sections: List<SectionInfo> = emptyList()
    private var currentSection: String = DEFAULT_SECTION

    private lateinit var textView: TextView
    private lateinit var button: Button
    private lateinit var buttonBack: Button
    private lateinit var updatedLabel: TextView
    private lateinit var sectionChip: TextView
    private lateinit var markwon: Markwon

    private var currentQuestion: String = ""
    private var currentAnswer: String = ""
    private var isAnswerShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        textView = findViewById(R.id.textView)
        button = findViewById(R.id.button)
        buttonBack = findViewById(R.id.buttonBack)

        setupActionBar()
        currentSection = deckPrefs().getString(KEY_CURRENT_SECTION, DEFAULT_SECTION)
            ?: DEFAULT_SECTION
        updateSectionChip()
        sectionChip.setOnClickListener { showSectionChooser() }

        markwon = buildMarkwon()
        updateUpdatedLabel()

        // 1. Мгновенно: кеш → assets → пусто
        qaPairs = loadFromCache(currentSection) ?: loadFromAssets(currentSection) ?: emptyList()
        initDeck(qaPairs)

        button.setOnClickListener {
            if (isAnswerShown) {
                showNextQuestion()
            } else {
                markwon.setMarkdown(textView, currentAnswer)
                isAnswerShown = true
                button.setText(R.string.next_question)
            }
        }

        buttonBack.setOnClickListener {
            showPreviousQuestion()
        }

        if (savedInstanceState != null) {
            currentQuestion = savedInstanceState.getString(KEY_QUESTION).orEmpty()
            currentAnswer = savedInstanceState.getString(KEY_ANSWER).orEmpty()
            isAnswerShown = savedInstanceState.getBoolean(KEY_IS_ANSWER_SHOWN, false)

            if (currentQuestion.isBlank()) {
                showCurrentQuestion()
            } else {
                updateBackButton()
                markwon.setMarkdown(
                    textView,
                    if (isAnswerShown) currentAnswer else currentQuestion
                )
                button.setText(
                    if (isAnswerShown) R.string.next_question else R.string.show_answer
                )
            }
        } else {
            showCurrentQuestion()
        }

        // 2. В фоне: сверить хеши разделов и докачать недостающие (только на Wi-Fi)
        refreshFromNetwork()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_QUESTION, currentQuestion)
        outState.putString(KEY_ANSWER, currentAnswer)
        outState.putBoolean(KEY_IS_ANSWER_SHOWN, isAnswerShown)
    }

    private fun buildMarkwon(): Markwon =
        Markwon.builder(this)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(this))
            .usePlugin(
                SyntaxHighlightPlugin.create(
                    Prism4j(CodeGrammars()),
                    Prism4jThemeDarkula.create(),
                )
            )
            .build()

    private fun setupActionBar() {
        val themedContext = supportActionBar?.themedContext ?: this
        val custom = LayoutInflater.from(themedContext)
            .inflate(R.layout.actionbar_title, null)
        updatedLabel = custom.findViewById(R.id.actionbarUpdated)
        sectionChip = custom.findViewById(R.id.actionbarSection)
        supportActionBar?.apply {
            setDisplayShowTitleEnabled(false)
            setDisplayShowCustomEnabled(true)
            setCustomView(
                custom,
                ActionBar.LayoutParams(
                    ActionBar.LayoutParams.MATCH_PARENT,
                    ActionBar.LayoutParams.MATCH_PARENT
                )
            )
        }
    }

    // ─── Разделы ────────────────────────────────────────────────────────────

    private fun updateSectionChip() {
        sectionChip.text = currentSection
    }

    private fun updateUpdatedLabel() {
        val updated = deckPrefs()
            .getLong(sectionKey(KEY_LAST_UPDATED), 0L)
        val text = if (updated > 0L) {
            val formatted = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                .format(Date(updated))
            getString(R.string.updated_at, formatted)
        } else {
            getString(R.string.updated_at, "—")
        }
        updatedLabel.text = text
    }

    private fun showSectionChooser() {
        val names = (sections.map { it.name } + knownSections() +
            listOf(currentSection, DEFAULT_SECTION))
            .distinct()
            .sortedBy { it.lowercase(Locale.ROOT) }
        if (names.isEmpty()) return

        val labels = names.map { name ->
            val total = sections.firstOrNull { it.name == name }?.total
            if (total != null) "$name ($total)" else name
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.select_section)
            .setSingleChoiceItems(labels, names.indexOf(currentSection)) { dialog, which ->
                dialog.dismiss()
                selectSection(names[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun selectSection(name: String) {
        if (name == currentSection) return
        currentSection = name
        deckPrefs().edit().putString(KEY_CURRENT_SECTION, name).apply()
        addKnownSection(name)
        updateSectionChip()
        updateUpdatedLabel()

        val cached = loadFromCache(name) ?: loadFromAssets(name)
        if (cached != null && cached.isNotEmpty()) {
            qaPairs = cached
            initDeck(qaPairs)
            showCurrentQuestion()
            // сверить хеш раздела и докачать остальные, если есть Wi-Fi
            refreshFromNetwork()
        } else {
            // нет кеша — покажем заглушку и скачаем раздел сразу
            // (явное переключение не ждёт Wi-Fi)
            qaPairs = emptyList()
            deck = emptyList()
            deckIndex = 0
            button.isEnabled = false
            buttonBack.isEnabled = false
            textView.text = getString(R.string.loading)
            downloadSectionNow(name)
        }
    }

    private fun knownSections(): Set<String> =
        deckPrefs().getStringSet(KEY_SECTIONS, emptySet()) ?: emptySet()

    private fun addKnownSection(name: String) {
        deckPrefs().edit()
            .putStringSet(KEY_SECTIONS, knownSections() + name)
            .apply()
    }

    private fun storeSections(list: List<SectionInfo>) {
        deckPrefs().edit()
            .putStringSet(KEY_SECTIONS, list.map { it.name }.toSet())
            .apply()
    }

    // ─── Колода ─────────────────────────────────────────────────────────────

    // Восстанавливаем колоду прошлого запуска (пройденные вопросы остаются
    // пройденными), если она совместима с текущим списком. Иначе перемешиваем.
    // Состояние колоды хранится отдельно для каждого раздела.
    private fun initDeck(pairs: List<QaPair>) {
        val prefs = deckPrefs()
        val byQuestion = pairs.associateBy { it.question }
        val savedOrder = prefs.getString(sectionKey(KEY_DECK_ORDER), null)

        if (savedOrder != null) {
            val questions = try {
                val arr = JSONArray(savedOrder)
                (0 until arr.length()).map { arr.getString(it) }
            } catch (e: Exception) {
                emptyList()
            }
            val restored = questions.mapNotNull { byQuestion[it] }
            if (restored.isNotEmpty()) {
                deck = restored
                val savedCurrent = prefs.getString(sectionKey(KEY_DECK_CURRENT), null)
                val fromCurrent = savedCurrent
                    ?.let { q -> restored.indexOfFirst { it.question == q } }
                    ?.takeIf { it >= 0 }
                deckIndex = fromCurrent
                    ?: prefs.getInt(sectionKey(KEY_DECK_INDEX), 0)
                        .coerceIn(0, restored.size - 1)
                return
            }
        }

        deck = pairs.shuffled()
        deckIndex = 0
        saveDeck()
    }

    private fun saveDeck() {
        val order = JSONArray()
        deck.forEach { order.put(it.question) }
        deckPrefs().edit()
            .putString(sectionKey(KEY_DECK_ORDER), order.toString())
            .putInt(sectionKey(KEY_DECK_INDEX), deckIndex)
            .putString(sectionKey(KEY_DECK_CURRENT), deck.getOrNull(deckIndex)?.question.orEmpty())
            .apply()
    }

    private fun showCurrentQuestion() {
        if (deck.isEmpty()) {
            textView.text = getString(R.string.no_questions)
            button.isEnabled = false
            buttonBack.isEnabled = false
            return
        }
        deckIndex = deckIndex.coerceIn(0, deck.size - 1)
        val pair = deck[deckIndex]
        currentQuestion = pair.question
        currentAnswer = pair.answer
        markwon.setMarkdown(textView, currentQuestion)
        isAnswerShown = false
        button.isEnabled = true
        button.setText(R.string.show_answer)
        updateBackButton()
    }

    private fun showNextQuestion() {
        if (deck.isEmpty()) return
        if (deckIndex >= deck.size - 1) {
            // круг пройден — раздаём новую колоду
            deck = qaPairs.shuffled()
            deckIndex = 0
        } else {
            deckIndex++
        }
        saveDeck()
        showCurrentQuestion()
    }

    private fun showPreviousQuestion() {
        if (deckIndex == 0) return
        deckIndex--
        saveDeck()
        showCurrentQuestion()
    }

    private fun updateBackButton() {
        buttonBack.isEnabled = deck.isNotEmpty() && deckIndex > 0
    }

    // Обновление списка с сервером применяется сразу: пройденная часть
    // колоды сохраняется, непройденные и новые вопросы перемешиваются
    // и ставятся после текущей позиции.
    private fun rebuildDeck(newPairs: List<QaPair>) {
        if (newPairs.isEmpty()) return
        val byQuestion = newPairs.associateBy { it.question }
        val oldQuestions = deck.map { it.question }.toSet()

        val seen = deck.take(deckIndex + 1).filter { it.question in byQuestion }
        val unseen = deck.drop(deckIndex + 1).filter { it.question in byQuestion }
        val added = newPairs.filter { it.question !in oldQuestions }

        deck = seen + (unseen + added).shuffled()
        // Текущий вопрос — последний в пройденной части
        deckIndex = (seen.size - 1).coerceIn(0, deck.size - 1)
        saveDeck()
    }

    // ─── Загрузка ─────────────────────────────────────────────────────────

    private fun cacheFileFor(section: String): File =
        File(filesDir, "cache_${safeFileName(section)}.json")

    private fun safeFileName(name: String): String =
        name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("") +
            '-' + name.hashCode()

    private fun loadFromCache(section: String): List<QaPair>? = try {
        val f = cacheFileFor(section)
        if (!f.exists()) null else parseQaJson(f.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    private fun loadFromAssets(section: String): List<QaPair>? = try {
        val json = assets.open("cache_${safeFileName(section)}.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        parseQaJson(json)
    } catch (e: Exception) {
        null
    }

    private fun parseQaJson(json: String): List<QaPair> {
        val array = JSONArray(json)
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            QaPair(
                question = obj.getString("question"),
                answer = obj.getString("answer"),
            )
        }
    }

    // ─── Сеть ─────────────────────────────────────────────────────────────

    // Автоматическое обновление: сначала сверяем хеши разделов из
    // /api/sections и качаем /api/full-section/<section> только если хеш
    // текущего раздела изменился (или кеша нет). Плюс тихо докачиваем
    // разделы без кеша, чтобы переключение было мгновенным.
    private fun refreshFromNetwork() {
        if (!isOnWifi()) return

        Thread {
            val requestedSection = currentSection
            val fresh = try {
                fetchSections()
            } catch (e: Exception) {
                return@Thread
            }

            val info = fresh.firstOrNull { it.name == requestedSection }
            val updatedPairs =
                if (info != null && sectionNeedsUpdate(requestedSection, info.hash)) {
                    downloadSection(requestedSection, info.hash)
                } else {
                    null
                }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sections = fresh
                storeSections(fresh)
                updateSectionChip()
                if (updatedPairs != null && requestedSection == currentSection) {
                    val wasEmpty = deck.isEmpty()
                    qaPairs = updatedPairs
                    rebuildDeck(updatedPairs)
                    // Текущий вопрос на экране не трогаем, кроме случая,
                    // когда до обновления показывали пустоту
                    if (wasEmpty && deck.isNotEmpty()) {
                        showCurrentQuestion()
                    } else {
                        updateBackButton()
                    }
                    updateUpdatedLabel()
                }
            }

            for (s in fresh) {
                if (s.name != requestedSection && sectionNeedsUpdate(s.name, s.hash)) {
                    downloadSection(s.name, s.hash)
                }
            }
        }.start()
    }

    // Явное скачивание раздела по выбору пользователя — без ограничения Wi-Fi.
    private fun downloadSectionNow(section: String) {
        Thread {
            val hash = try {
                fetchSections().firstOrNull { it.name == section }?.hash
            } catch (e: Exception) {
                null
            }
            val pairs = downloadSection(section, hash)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (section != currentSection) return@runOnUiThread
                if (pairs != null && pairs.isNotEmpty()) {
                    qaPairs = pairs
                    initDeck(pairs)
                    showCurrentQuestion()
                    updateUpdatedLabel()
                } else {
                    textView.text = getString(R.string.no_questions)
                }
            }
        }.start()
    }

    private fun fetchSections(): List<SectionInfo> {
        val json = JSONObject(httpGet(API_SECTIONS))
        if (!json.optBoolean("success", true)) error("sections: success=false")
        val arr = json.getJSONArray("sections")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SectionInfo(
                name = o.getString("name"),
                total = o.optInt("total"),
                hash = o.getString("hash"),
            )
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    // Скачивает полную выгрузку раздела; кеш и хеш обновляет только при
    // непустом ответе. Возвращает пары вопрос/ответ или null при ошибке.
    private fun downloadSection(section: String, hash: String?): List<QaPair>? {
        val json = try {
            httpGet("$BASE_URL/api/full-section/${Uri.encode(section)}")
        } catch (e: Exception) {
            return null
        }
        val pairs = try {
            parseQaJson(json)
        } catch (e: Exception) {
            null
        }
        if (pairs.isNullOrEmpty()) return null
        writeCache(cacheFileFor(section), json)
        if (hash != null) {
            deckPrefs().edit().putString(sectionKeyOf(section, KEY_SECTION_HASH), hash).apply()
            markUpdated(section)
        }
        return pairs
    }

    private fun sectionNeedsUpdate(section: String, hash: String): Boolean =
        !cacheFileFor(section).exists() ||
            deckPrefs().getString(sectionKeyOf(section, KEY_SECTION_HASH), null) != hash

    private fun deckPrefs(): SharedPreferences =
        getSharedPreferences(DECK_PREFS, Context.MODE_PRIVATE)

    // Ключи prefs (и кеш-файлов) — отдельные на каждый раздел
    private fun sectionKey(base: String): String = sectionKeyOf(currentSection, base)

    private fun sectionKeyOf(section: String, base: String): String = "$base:$section"

    private fun markUpdated(section: String) {
        deckPrefs().edit()
            .putLong(sectionKeyOf(section, KEY_LAST_UPDATED), System.currentTimeMillis())
            .apply()
    }

    private fun writeCache(dst: File, json: String) {
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(dst)) {
            dst.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    // Accept-Encoding не ставим вручную: HttpURLConnection сам запрашивает
    // gzip и прозрачно распаковывает ответ (сжатие включено на nginx).
    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
