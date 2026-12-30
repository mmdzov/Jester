package dev.jester.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jester.agent.CloudSpeech
import dev.jester.agent.CustomProvider
import dev.jester.agent.CustomProviders
import dev.jester.agent.KeyCheck
import dev.jester.agent.Picks
import dev.jester.agent.Redact
import dev.jester.agent.Slots
import dev.jester.agent.Spec
import dev.jester.agent.asMap
import dev.jester.agent.map
import dev.jester.agent.str
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private val http: OkHttpClient by lazy { OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build() }

/** Save a chosen OpenRouter model. Choosing the profile's own default clears the override. */
fun applyModel(prefs: Prefs, id: String, hasCredits: Boolean) {
    val roles = Picks.rolesFor(id, hasCredits = hasCredits)
    val profile = Picks.profileChain().firstOrNull()?.let { Picks.rolesFor(it).getValue("planner") }
    val planner = roles.getValue("planner")
    prefs.plannerChain = if (planner == profile) "" else planner.joinToString(", ")
    prefs.grounderChain = roles["grounder"]?.joinToString(", ") ?: ""
}

/** The OpenRouter model at the front of the planner chain now (custom chain or the profile's). */
fun modelInUse(prefs: Prefs): String? {
    val custom = prefs.plannerChain.split(",").map { it.trim() }.firstOrNull { ":" in it }
    val ref = custom ?: Slots.preset(prefs.profile, "planner").firstOrNull()
    return ref?.takeIf { it.startsWith("openrouter:") }?.substringAfter(":")
}

/** "Clicker: X · Planner: Y · Voice: Z", from the settings and keys in force. */
fun rolesLine(app: JesterApp): String = try {
    val cfg = app.prefs.agentConfig(app.keys)
    val phone = "this phone's speech recogniser"
    // Hands-free and the microphone button each have their own setting; name the one that is listening.
    Slots.line(cfg, if (ListenService.active.value) (if (app.prefs.handsFreeEngine != "phone") CloudSpeech(cfg).model?.let { Slots.display(it) } ?: "no key" else phone)
        else if (app.prefs.voiceEngine == "groq" && app.keys.has("GROQ_API_KEY")) CloudSpeech.GROQ else phone)
} catch (e: Exception) { Redact.apply(e.message ?: e.javaClass.simpleName) }

/** The planner's new choice after a key was saved, when no model was chosen yet: Gemini's free tier for a Gemini key alone. */
private fun afterSaving(pid: String, app: JesterApp): String = when {
    pid == "gemini" && !app.keys.has("OPENROUTER_API_KEY") && app.prefs.plannerChain.isEmpty() -> {
        app.prefs.plannerChain = "gemini:@free-flash"; app.prefs.grounderChain = "gemini:@free-flash"
        "Saved. Jester will use Gemini Flash on the free tier for everything."
    }
    else -> "${KeyCheck.name(pid)} key saved. Your other keys stay as they are."
}

/**
 * Paste a key. The button names the provider the key looks like, so pressing it is your say-so; the key is then
 * checked with that provider and no other, and saved only if it isn't refused. Each provider keeps its own key.
 */
@Composable
fun KeyAndModels(onChange: () -> Unit = {}) {
    val app = JesterApp.instance
    val keys = app.keys
    val scope = rememberCoroutineScope()
    var value by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // text, isError
    var busy by remember { mutableStateOf(false) }
    var keyVersion by remember { mutableIntStateOf(0) }
    val pid = KeyCheck.guess(value)

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(value, { value = it.trim(); message = null }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        label = { Text("Paste a key (OpenRouter sk-or-…, Gemini AIza…)") }, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = pid != null && !busy, onClick = {
            val v = value
            val p = pid ?: return@Button
            busy = true; message = "Checking the key with ${KeyCheck.name(p)}…" to false
            scope.launch {
                val r = withContext(Dispatchers.IO) { KeyCheck.test(p, v, http) }
                busy = false
                if (!r.ok) { message = r.text to true; return@launch }
                keys.set(keyEnv(p), v); value = ""; keyVersion++; onChange()
                message = afterSaving(p, app) to false
            }
        }) { Text(pid?.let { "Save as ${KeyCheck.name(it)} key" } ?: "Save key") }
        Spacer(Modifier.width(12.dp))
        val hint = if (value.isNotEmpty() && pid == null)
            "This key's start doesn't say whose it is. If it is from your own provider, add that provider in Settings → Providers, under “Your own provider”, and paste the key there." to true
            else message
        hint?.let { (t, err) -> Text(t, fontSize = 13.sp, color = if (err) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary) }
    }
    if (keys.has("OPENROUTER_API_KEY")) ModelPicker(keyVersion, onChange)
}

fun keyEnv(pid: String): String = Spec.catalog().map("providers").map(pid).str("key_env")

/** One row per provider: its key's last four characters, with Add or Replace, Test and Remove. */
@Composable
fun Providers(onChange: () -> Unit) {
    val app = JesterApp.instance
    val keys = app.keys
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<Map<String, KeyCheck.Result>>(emptyMap()) }
    var refresh by remember { mutableIntStateOf(0) }
    // A key or a provider changed: the model list on the phone no longer says what you can use.
    fun changed() { refresh++; ModelLists.forget(); onChange() }
    val more = Spec.catalog().map("providers").filter { (pid, p) -> pid !in KeyCheck.NAMES && p.asMap()?.get("key_env") != null }.keys

    key(refresh) {
        (KeyCheck.NAMES.keys + more.filter { keys.has(keyEnv(it)) }).forEach { pid ->
            val saved = keys.hint(keyEnv(pid))
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(KeyCheck.name(pid), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(saved ?: "no key", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { editing = pid }) { Text(if (saved == null) "Add" else "Replace") }
                    if (saved != null) {
                        TextButton(onClick = {
                            results = results - pid
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { KeyCheck.test(pid, keys.get(keyEnv(pid)) ?: "", http) }
                                results = results + (pid to r)
                            }
                        }) { Text("Test") }
                        TextButton(onClick = { removing = pid }) { Text("Remove") }
                    }
                }
                results[pid]?.let { Text(it.text, fontSize = 13.sp, color = if (it.ok) JColors.ok else MaterialTheme.colorScheme.error) }
            }
        }
    }
    CustomProvidersSection { changed() }
    editing?.let { pid ->
        var v by remember(pid) { mutableStateOf("") }
        val other = KeyCheck.guess(v.trim())?.takeIf { it != pid }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(KeyCheck.name(pid) + " key") },
            text = { Column {
                OutlinedTextField(v, { v = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text(if (keys.has(keyEnv(pid))) "Paste the new key" else "Paste the key") })
                if (other != null) Text("This looks like a ${KeyCheck.name(other)} key. Save it here only if you're sure.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { keys.set(keyEnv(pid), v); results = results - pid; editing = null; changed() }) {
                Text(if (other != null) "Save anyway" else "Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
    removing?.let { pid ->
        val uses = remember(pid) { runCatching { Slots.affected(app.prefs.agentConfig(keys), pid) }.getOrDefault(emptyList()) }
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove the ${KeyCheck.name(pid)} key?") },
            text = { Text(uses.joinToString("\n").ifEmpty { "No job uses it right now." }) },
            confirmButton = { TextButton(onClick = { keys.remove(keyEnv(pid)); results = results - pid; removing = null; changed() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } })
    }
}

/** What the form is about to save, kept while "Save anyway" is on offer. [newKey]: null keeps the saved key. */
private class PendingCustom(val id: String, val name: String, val url: String, val key: String, val newKey: String?)

/**
 * Your own OpenAI-compatible providers: any service or server, named by you, with its key encrypted like the
 * others and sent only to it. Saving asks it for its model list first; a refused key is never saved, and one
 * that can't be reached can be saved anyway, because the phone may simply be offline.
 */
@Composable
private fun CustomProvidersSection(onChange: () -> Unit) {
    val app = JesterApp.instance
    val prefs = app.prefs
    val keys = app.keys
    val scope = rememberCoroutineScope()
    var mine by remember { mutableStateOf(prefs.customProviders()) }
    var formFor by remember { mutableStateOf<String?>(null) }   // "" adds one, an id edits it, null: no form
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // text, isError
    var results by remember { mutableStateOf<Map<String, KeyCheck.Result>>(emptyMap()) }
    var removing by remember { mutableStateOf<CustomProvider?>(null) }
    var pending by remember { mutableStateOf<PendingCustom?>(null) }
    val editing = mine.firstOrNull { it.id == formFor }

    fun changed(text: String) {
        mine = prefs.customProviders(); formFor = null; key = ""; pending = null
        message = text to false; onChange()
        scope.launch { ModelLists.load() }   // its models, without waiting for the Models page
    }

    fun save(candidate: PendingCustom, anyway: Boolean = false) {
        try {
            val saved = if (candidate.id.isEmpty()) prefs.addCustomProvider(candidate.name, candidate.url, candidate.key, keys)
                else prefs.updateCustomProvider(candidate.id, candidate.name, candidate.url, candidate.newKey, keys)
            results = results - saved.id
            changed(when {
                candidate.id.isNotEmpty() -> "${saved.label} saved. Its models are loaded again in Settings → Models."
                anyway -> "${saved.label} added without a successful test. Next: pick its models in Settings → Models."
                else -> "${saved.label} added. Next: pick its models in Settings → Models — give the planner, or another job, one of them."
            })
        } catch (e: IllegalArgumentException) { message = (e.message ?: "That provider can't be saved.") to true }
    }

    fun checkAndSave() {
        if (busy) return
        val candidate = try {
            val clean = CustomProviders.cleanName(name)
            if (clean.isEmpty()) throw IllegalArgumentException("Give the provider a name.")
            val base = CustomProviders.checkUrl(url)
            val id = editing?.id ?: CustomProviders.newId(clean, mine.map { it.id }.toSet())
            val typed = key.trim()
            if (typed.any { it.isWhitespace() }) throw IllegalArgumentException("That key has spaces or line breaks in it; paste it again as one line.")
            val effective = when {
                typed.isNotEmpty() -> typed
                editing != null && !removeKey -> keys.get(editing.keyEnv) ?: ""
                else -> ""
            }
            val newKey = when {
                typed.isNotEmpty() -> typed
                editing != null && removeKey -> ""
                editing == null -> ""
                else -> null   // blank in the form keeps the saved key
            }
            pending = null; message = "Checking $clean…" to false
            PendingCustom(editing?.id ?: "", clean, base, effective, newKey) to id
        } catch (e: IllegalArgumentException) {
            message = (e.message ?: "That provider can't be saved.") to true; return
        }
        val (want, id) = candidate
        val form = formFor
        busy = true
        scope.launch {
            val probe = CustomProvider(id, want.name, want.url, want.key.isNotEmpty())
            val r = withContext(Dispatchers.IO) { KeyCheck.test(id, want.key, http, mapOf(id to probe.configMap())) }
            busy = false
            if (formFor != form) return@launch   // the form moved on while checking; don't save behind the user's back
            when {
                r.ok -> save(want)
                r.refused -> message = "${r.text} It wasn't saved." to true
                else -> { pending = want; message = r.text to true }
            }
        }
    }

    fun openForm(provider: CustomProvider?) {
        formFor = provider?.id ?: ""; name = provider?.label ?: ""; url = provider?.baseUrl ?: ""
        key = ""; removeKey = false; pending = null; message = null
    }

    Section("Your own provider")
    Note("Any service or server with an OpenAI-compatible API. Its key is encrypted like the others and only ever sent to it.")
    mine.forEach { provider ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(provider.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(provider.baseUrl, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (provider.hasKey) keys.hint(provider.keyEnv)?.let { "key saved ($it)" } ?: "key missing" else "no key",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                TextButton(enabled = !busy, onClick = {
                    results = results - provider.id
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            KeyCheck.test(provider.id, keys.get(provider.keyEnv) ?: "", http, mapOf(provider.id to provider.configMap())) }
                        results = results + (provider.id to r)
                    }
                }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Test ${provider.label}" }) { Text("Test") }
                TextButton(enabled = !busy, onClick = { openForm(provider) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Edit ${provider.label}" }) { Text("Edit") }
                TextButton(enabled = !busy, onClick = { removing = provider },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Remove ${provider.label}" }) { Text("Remove") }
            }
            results[provider.id]?.let { Text(it.text, fontSize = 13.sp, color = if (it.ok) JColors.ok else MaterialTheme.colorScheme.error) }
        }
    }
    if (formFor == null) {
        Button(enabled = !busy, onClick = { openForm(null) },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Add your own provider" }) { Text("Add your own provider") }
    } else {
        Spacer(Modifier.height(8.dp))
        Text(if (editing == null) "Add a custom OpenAI-compatible provider" else "Edit ${editing.label}",
            fontSize = 15.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(name, { name = it; pending = null }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth()
            .semantics { contentDescription = "Provider name" },
            label = { Text("Name") }, placeholder = { Text("e.g. Token Harbor") })
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(url, { url = it; pending = null }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth()
            .semantics { contentDescription = "Provider base URL" },
            label = { Text("Base URL") }, placeholder = { Text("https://api.example.com/v1") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(key, { key = it; pending = null }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth()
            .semantics { contentDescription = "Provider API key" },
            label = { Text("API key (optional)") }, visualTransformation = PasswordVisualTransformation(),
            placeholder = { Text(if (editing?.hasKey == true) "Leave blank to keep the saved key" else "Paste the key, if it needs one") })
        if (editing != null && editing.hasKey) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable { removeKey = !removeKey; pending = null }
            .semantics { contentDescription = "Remove the saved ${editing.label} key" }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(removeKey, { removeKey = it; pending = null })
            Text("Remove the saved key", fontSize = 14.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy, onClick = { checkAndSave() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (busy) "Checking…" else if (editing == null) "Save provider" else "Save changes") }
            pending?.let { want ->
                TextButton(enabled = !busy, onClick = { save(want, anyway = true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save anyway") }
            }
            TextButton(enabled = !busy, onClick = { formFor = null; key = ""; pending = null; message = null },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
    message?.let { (text, error) ->
        Text(text, Modifier.padding(top = 6.dp), fontSize = 13.sp,
            color = if (error) MaterialTheme.colorScheme.error else JColors.ok)
    }
    removing?.let { provider ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove ${provider.label}?") },
            text = { Text("Jobs using its models will lose them and fall back to their next model or the preset. Its key is deleted too.") },
            confirmButton = { TextButton(onClick = {
                prefs.removeCustomProvider(provider.id, keys)
                results = results - provider.id; removing = null
                changed("${provider.label} removed.")
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } })
    }
}

/** Suggestions from OpenRouter's live list (free to read); Jester picks one, the user can choose another. Only the
 *  "Measure speed" button asks models to answer. */
@Composable
fun ModelPicker(keyVersion: Int = 0, onChange: () -> Unit = {}) {
    val app = JesterApp.instance
    val prefs = app.prefs
    val key = app.keys.get("OPENROUTER_API_KEY") ?: return
    var models by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var suggestions by remember { mutableStateOf<List<Picks.Suggestion>>(emptyList()) }
    var speeds by remember { mutableStateOf(prefs.speeds) }
    var measuring by remember { mutableStateOf(false) }
    var hasCredits by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Loading models…") }
    var inUse by remember(prefs.plannerChain, prefs.profile) { mutableStateOf(modelInUse(prefs)) }
    val scope = rememberCoroutineScope()

    fun known() = speeds.mapValues { it.value.first }.ifEmpty { null }

    suspend fun time(ids: List<String>) {
        measuring = true; status = "Measuring speed: one tiny request to each of ${ids.size} models…"
        val now = System.currentTimeMillis()
        val got = withContext(Dispatchers.IO) {
            Picks.measure(key, ids, http).also { r -> r.values.forEach { app.ledger.add(it.costUsd ?: 0.0) } } }
        prefs.speeds = prefs.speeds + got.mapValues { it.value.seconds to now }
        speeds = prefs.speeds
        suggestions = Picks.suggest(models, latency = known())
        measuring = false
        status = if (got.values.any { it.seconds != null }) "Measured on your connection. Tap a model to use it."
            else "No model answered the speed test. Check your OpenRouter credits."
    }

    fun use(s: Picks.Suggestion) {
        val ref = "openrouter:${s.id}"
        if (hasCredits) prefs.choose("planner", Slots.with(ref, prefs.chainOf("planner").ifEmpty { Slots.preset(prefs.profile, "planner") }, Slots.preset(prefs.profile, "planner")), ModelLists.list.value)
        else applyModel(prefs, s.id, false)
        inUse = modelInUse(prefs); status = "Planner: ${s.name}."; onChange()
    }

    LaunchedEffect(keyVersion) {
        try {
            val info = withContext(Dispatchers.IO) { Picks.keyInfo(key, http) }
            if (!info.ok) { status = info.error; return@LaunchedEffect }
            hasCredits = info.hasCredits
            val list = withContext(Dispatchers.IO) { Picks.fetchModels(http) }
            models = list
            suggestions = Picks.suggest(list, latency = known())
            val mine = prefs.chainOf("planner")
            // A model or preset you chose stays; only a set-up nobody chose, or one this account can't run, gets Jester's pick.
            val keep = if (mine.isEmpty()) prefs.asItWas && hasCredits || prefs.presetChosen && (hasCredits || prefs.profile.endsWith("-free"))
                else Slots.keep(mine, list.map { it.str("id") }.toSet(), hasCredits)
            if (!keep) Picks.defaultChoice(suggestions, hasCredits)?.let { applyModel(prefs, it, hasCredits); onChange() }
            inUse = modelInUse(prefs)
            status = if (!hasCredits) "This OpenRouter account has no credits, so Jester chose a free model (daily request limit). Add credits at openrouter.ai/credits for the others."
                else "Tap a model to make it the planner."
        } catch (e: Exception) {
            status = Redact.apply("Couldn't load models: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    Spacer(Modifier.height(10.dp))
    Text(status, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    suggestions.forEach { s ->
        val selected = s.id == inUse
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) JColors.selected else JColors.surface)
            .border(1.dp, if (selected) JColors.white else JColors.line, RoundedCornerShape(14.dp))
            .clickable { use(s) }
            .padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, { use(s) })
            Column(Modifier.weight(1f)) {
                Text(s.labels.joinToString(" · ") { it.replaceFirstChar(Char::uppercase) } + if (selected) "  ✓ planner" else "",
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(s.name, fontSize = 14.sp)
                val cost = if (s.free) "free (daily limit)" else s.costTask?.let { "from $" + String.format(Locale.US, "%.4f", it) + " per 20-step task" } ?: "price unknown"
                val speed = speeds[s.id]?.let { (sec, at) ->
                    val day = java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(java.util.Date(at))
                    if (sec == null) " · no answer on $day" else " · " + String.format(Locale.US, "%.2f", sec) + " s measured on $day" } ?: ""
                Text(cost + speed, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (suggestions.isNotEmpty()) {
        val ids = suggestions.map { it.id }.take(Picks.MAX_TESTS)
        TextButton(enabled = !measuring, onClick = { scope.launch { time(ids) } }) {
            Text("Measure speed (${ids.size} models, ${Picks.testCostText(Picks.testCost(ids, models))})") }
        Text("Cost is an estimate at OpenRouter's lowest listed price. Speeds are measured only when you press the button and kept for 7 days.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
