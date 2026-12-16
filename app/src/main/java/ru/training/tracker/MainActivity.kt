package ru.training.tracker

import android.app.DatePickerDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru-RU"))
private fun LocalDate.display() = format(dateFormat)
private enum class Screen(val title: String) {
    WORKOUTS("Тренировки"),
    STATISTICS("Статистика"),
    CLIENTS("Клиенты")
}

private const val backupTitle = "Резервное копирование"

private val mist = Color(0xFFF7F9FB)
private val paleBlue = Color(0xFF8FC1E3)
private val mediumBlue = Color(0xFF5085A5)
private val deepBlue = Color(0xFF31708E)
private val ink = Color(0xFF172F3E)
private val mutedInk = Color(0xFF3B5667)
private val softSurface = Color(0xFFE6EFF5)
private val tintedSurface = Color(0xFFDCEBF4)

private val colors = lightColorScheme(
    primary = deepBlue,
    onPrimary = mist,
    primaryContainer = paleBlue,
    onPrimaryContainer = ink,
    inversePrimary = paleBlue,
    secondary = mediumBlue,
    onSecondary = Color(0xFF11191F),
    secondaryContainer = tintedSurface,
    onSecondaryContainer = ink,
    tertiary = deepBlue,
    onTertiary = mist,
    tertiaryContainer = paleBlue,
    onTertiaryContainer = ink,
    background = mist,
    onBackground = ink,
    surface = mist,
    onSurface = ink,
    surfaceVariant = tintedSurface,
    onSurfaceVariant = mutedInk,
    surfaceTint = deepBlue,
    inverseSurface = ink,
    inverseOnSurface = mist,
    outline = Color(0xFF5C7585),
    outlineVariant = mediumBlue,
    error = Color(0xFF9A2B28),
    onError = mist,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceDim = tintedSurface,
    surfaceBright = mist,
    surfaceContainerLowest = mist,
    surfaceContainerLow = softSurface,
    surfaceContainer = softSurface,
    surfaceContainerHigh = tintedSurface,
    surfaceContainerHighest = tintedSurface
)

@Composable
private fun accentButtonColors() = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.tertiary,
    contentColor = MaterialTheme.colorScheme.onTertiary
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = LedgerStore(this)
        val initial = runCatching { store.load() }
        setContent {
            MaterialTheme(colorScheme = colors) {
                if (initial.isSuccess) Tracker(store, initial.getOrThrow())
                else Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text("Не удалось открыть локальные данные. Файл сохранён на устройстве.")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tracker(store: LedgerStore, initial: Ledger) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ledger by remember { mutableStateOf(initial) }
    val screenCount = Screen.entries.size
    val pagerState = key("cyclic-pager") {
        rememberPagerState(initialPage = (Int.MAX_VALUE / 2 / screenCount) * screenCount) { Int.MAX_VALUE }
    }
    val pageStateHolder = rememberSaveableStateHolder()
    val screen = Screen.entries[pagerState.currentPage % screenCount]
    var dayText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val day = LocalDate.parse(dayText)
    var picker by rememberSaveable { mutableStateOf(false) }
    var statisticsClientId by rememberSaveable { mutableStateOf<String?>(null) }
    val statisticsClient = ledger.clients.firstOrNull { it.id == statisticsClientId }
    var showingBackup by rememberSaveable { mutableStateOf(false) }
    val showingDetail = picker || statisticsClient != null || showingBackup
    val closeDetail: () -> Unit = {
        picker = false
        statisticsClientId = null
        showingBackup = false
    }
    var visitEditor by remember { mutableStateOf<Pair<Client, Visit?>?>(null) }
    var clientEditor by remember { mutableStateOf<Client?>(null) }
    val createClient: () -> Unit = {
        clientEditor = Client(UUID.randomUUID().toString(), "", 0, 0)
    }
    var archive by remember { mutableStateOf<Client?>(null) }
    var removeVisit by remember { mutableStateOf<Visit?>(null) }
    var pendingRestore by remember { mutableStateOf<Ledger?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)

    fun notify(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun commit(next: Ledger): Boolean = try {
        store.save(next)
        ledger = next
        true
    } catch (_: Exception) {
        notify("Не удалось сохранить данные")
        false
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val snapshot = ledger
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                            .use { it.write(snapshot.encode()) }
                    }
                }
                notify(if (result.isSuccess) "Резервная копия сохранена" else "Не удалось сохранить копию")
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openInputStream(uri))
                        .use { Ledger.decode(it.readBytes()) }
                }
            }
            result.onSuccess { pendingRestore = it }
                .onFailure { notify("Не удалось прочитать резервную копию") }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = {
            ModalDrawerSheet(drawerState = drawer, modifier = Modifier.widthIn(max = 300.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text("Тренировки", Modifier.padding(24.dp), style = MaterialTheme.typography.headlineSmall)
                    Screen.entries.forEach { destination ->
                        NavigationDrawerItem(
                            label = { Text(destination.title) },
                            selected = screen == destination && !showingDetail,
                            onClick = {
                                closeDetail()
                                scope.launch {
                                    val page = pagerState.currentPage
                                    val forward = (destination.ordinal - page % screenCount + screenCount) % screenCount
                                    val offset = if (forward <= screenCount / 2) forward else forward - screenCount
                                    pagerState.scrollToPage(page + offset)
                                    drawer.close()
                                }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    }
                    NavigationDrawerItem(
                        label = { Text(backupTitle) },
                        selected = showingBackup,
                        onClick = {
                            closeDetail()
                            showingBackup = true
                            scope.launch { drawer.close() }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
            }
        }) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Scaffold(topBar = {
                    TopAppBar(title = {
                        Text(when {
                            picker -> "Добавить клиента"
                            statisticsClient != null -> "Статистика клиента"
                            showingBackup -> backupTitle
                            else -> screen.title
                        })
                    },
                        navigationIcon = {
                            if (showingDetail) TextButton(onClick = closeDetail) { Text("Назад") }
                        },
                        actions = {
                            TextButton(onClick = { scope.launch { drawer.open() } }) { Text("Меню") }
                        })
                }) { padding ->
                    val modifier = Modifier.fillMaxSize().padding(padding)
                    if (showingBackup) {
                        Column(
                            modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Копия включает клиентов, фотографии, тарифы, посещения и оплаты. Статистика восстанавливается по истории посещений.")
                            Button(
                                colors = accentButtonColors(),
                                onClick = { export.launch("Coach Log-${LocalDate.now()}.json") },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сохранить резервную копию") }
                            OutlinedButton(
                                onClick = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Восстановить из копии") }
                        }
                    } else if (picker) {
                        Column(modifier) {
                            OutlinedButton(
                                onClick = createClient,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                            ) {
                                Text("Новый клиент")
                            }
                            PeopleList(ledger, Modifier.weight(1f), day, onSelect = { visitEditor = it to null })
                        }
                    } else if (statisticsClient != null) {
                        val clientVisits = remember(ledger.visits, statisticsClient.id) {
                            ledger.visits.filter { it.client == statisticsClient.id }
                        }
                        key(statisticsClient.id) {
                            val exitOnSwipe = modifier.pointerInput(statisticsClient.id) {
                                val threshold = 56.dp.toPx()
                                var distance = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { distance = 0f },
                                    onDragEnd = { if (distance <= -threshold) closeDetail() },
                                    onHorizontalDrag = { _, amount -> distance += amount }
                                )
                            }
                            Statistics(clientVisits, exitOnSwipe, clientName = statisticsClient.name)
                        }
                    } else {
                        HorizontalPager(state = pagerState, modifier = modifier, userScrollEnabled = drawer.isClosed) { page ->
                            val destination = Screen.entries[page % screenCount]
                            pageStateHolder.SaveableStateProvider(destination.name) {
                                val pageModifier = Modifier.fillMaxSize()
                                when (destination) {
                                    Screen.WORKOUTS -> Workout(
                                        ledger, day, pageModifier, { dayText = it.toString() },
                                        { picker = true }, createClient, { client, visit -> visitEditor = client to visit },
                                        { removeVisit = it }
                                    )
                                    Screen.STATISTICS -> Statistics(ledger.visits, pageModifier)
                                    Screen.CLIENTS -> Column(pageModifier.padding(horizontal = 16.dp)) {
                                        Button(
                                            colors = accentButtonColors(),
                                            onClick = createClient,
                                            modifier = Modifier.fillMaxWidth()
                                        ) { Text("Новый клиент") }
                                        PeopleList(
                                            ledger, Modifier.weight(1f),
                                            onSelect = { clientEditor = it },
                                            onArchive = { archive = it },
                                            onStatistics = { statisticsClientId = it.id }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    androidx.activity.compose.BackHandler(showingDetail && drawer.isClosed, onBack = closeDetail)

    clientEditor?.let { client ->
        ClientEditor(client, { clientEditor = null }) { next ->
            val clients = ledger.clients.filterNot { it.id == next.id } + next
            if (commit(ledger.copy(clients = clients))) clientEditor = null
        }
    }
    visitEditor?.let { (client, visit) ->
        VisitEditor(client, visit, { visitEditor = null }) { kind, amount ->
            val visitDay = visit?.day ?: day
            val visits = ledger.visits.filterNot { it.day == visitDay && it.client == client.id }
            if (commit(ledger.copy(visits = visits + Visit(visitDay, client.id, kind, amount)))) {
                visitEditor = null
            }
        }
    }
    archive?.let { client ->
        Confirm(
            if (client.archived) "Вернуть клиента?" else "Архивировать клиента?",
            if (client.archived) client.name else "Отправить «${client.name}» в архив? Посещения и оплаты сохранятся.",
            dismiss = { archive = null },
            confirmLabel = if (client.archived) "Вернуть" else "В архив"
        ) {
            if (commit(ledger.copy(clients = ledger.clients.map {
                if (it.id == client.id) it.copy(archived = !it.archived) else it
            }))) archive = null
        }
    }
    removeVisit?.let { visit ->
        Confirm("Удалить посещение?", "Сумма посещения будет вычтена из итогов.", { removeVisit = null }) {
            if (commit(ledger.copy(visits = ledger.visits - visit))) removeVisit = null
        }
    }
    pendingRestore?.let { restored ->
        Confirm("Восстановить копию?",
            "Текущие данные будут заменены. В копии клиентов: ${restored.clients.size}, посещений: ${restored.visits.size}.",
            { pendingRestore = null }) {
            if (commit(restored)) {
                pendingRestore = null
                notify("Данные восстановлены")
            }
        }
    }
}

@Composable
private fun Confirm(
    title: String,
    detail: String,
    dismiss: () -> Unit,
    confirmLabel: String = "Подтвердить",
    confirm: () -> Unit
) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(detail) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
        confirmButton = { Button(colors = accentButtonColors(), onClick = confirm) { Text(confirmLabel) } })
}

@Composable
internal fun DateButton(date: LocalDate, label: String = date.display(), onChange: (LocalDate) -> Unit) {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        DatePickerDialog(context, { _, year, month, day -> onChange(LocalDate.of(year, month + 1, day)) },
            date.year, date.monthValue - 1, date.dayOfMonth).show()
    }) { Text(label) }
}

@Composable
private fun Workout(
    ledger: Ledger, day: LocalDate, modifier: Modifier, onDay: (LocalDate) -> Unit,
    add: () -> Unit, createClient: () -> Unit, edit: (Client, Visit) -> Unit, remove: (Visit) -> Unit
) {
    val visits = ledger.visits.filter { it.day == day }
    val people = ledger.clients.associateBy(Client::id)
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateButton(day, onChange = onDay)
                if (day != LocalDate.now()) TextButton(onClick = { onDay(LocalDate.now()) }) { Text("Сегодня") }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("Получено", style = MaterialTheme.typography.labelLarge)
                    Text(money(visits.sumOf(Visit::amount)), style = MaterialTheme.typography.headlineLarge)
                    Text("Посещений: ${visits.size}")
                }
            }
        }
        item { Button(colors = accentButtonColors(), onClick = add, modifier = Modifier.fillMaxWidth()) { Text("Добавить клиента") } }
        item {
            OutlinedButton(onClick = createClient, modifier = Modifier.fillMaxWidth()) {
                Text("Новый клиент")
            }
        }
        if (visits.isEmpty()) item { Text("За этот день пока нет посещений.") }
        items(visits, key = { it.client }) { visit ->
            val client = people.getValue(visit.client)
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    PersonRow(client, "${visit.kind.label} · ${money(visit.amount)}")
                    Row {
                        TextButton(onClick = { edit(client, visit) }) { Text("Изменить") }
                        TextButton(onClick = { remove(visit) }) { Text("Удалить") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PeopleList(
    ledger: Ledger, modifier: Modifier, day: LocalDate? = null,
    onSelect: (Client) -> Unit, onArchive: (Client) -> Unit = {}, onStatistics: (Client) -> Unit = {}
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sorting by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val counts = ledger.visits.groupingBy(Visit::client).eachCount()
    val last = ledger.visits.groupBy(Visit::client).mapValues { (_, visits) -> visits.maxOf(Visit::day) }
    val added = ledger.visits.filter { it.day == day }.map(Visit::client).toSet()
    val alphabetical = compareBy<Client> { it.name.lowercase(Locale.ROOT) }
    val comparator = when (sorting) {
        1 -> alphabetical
        2 -> compareByDescending<Client> { last[it.id] }.then(alphabetical)
        else -> compareByDescending<Client> { counts[it.id] ?: 0 }.then(alphabetical)
    }
    val filters = if (day == null) listOf("Активные", "Архив", "Все")
        else listOf("Не добавлены", "Посещали", "Новые")
    val people = ledger.clients.filter { client ->
        client.name.contains(query.trim(), ignoreCase = true) && if (day == null) {
            filter == 2 || client.archived == (filter == 1)
        } else {
            !client.archived && client.id !in added && when (filter) {
                1 -> client.id in counts
                2 -> client.id !in counts
                else -> true
            }
        }
    }.sortedWith(comparator)
    Column(modifier.padding(if (day != null) 16.dp else 0.dp)) {
        OutlinedTextField(query, { query = it }, label = { Text("Поиск по имени") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuChoice(listOf("По посещениям", "По имени", "По последнему визиту"), sorting,
                Modifier.weight(1f)) { sorting = it }
            MenuChoice(filters, filter, Modifier.weight(1f)) { filter = it }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)) {
            if (people.isEmpty()) item { Text("Клиенты не найдены.", Modifier.padding(vertical = 12.dp)) }
            items(people, key = Client::id) { client ->
                Card(onClick = { onSelect(client) }) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        PersonRow(client, "Групп. ${money(client.group)} · Перс. ${money(client.personal)} · Визитов: ${counts[client.id] ?: 0}")
                        if (day == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onStatistics(client) }, modifier = Modifier.weight(1f)) {
                                    Text("Статистика")
                                }
                                TextButton(onClick = { onArchive(client) }, modifier = Modifier.weight(1f)) {
                                    Text(if (client.archived) "Вернуть из архива" else "В архив")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MenuChoice(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(labels[selected]) }
        DropdownMenu(expanded, { expanded = false }) {
            labels.forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; onSelect(index) })
            }
        }
    }
}

@Composable
private fun PersonRow(client: Client, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(client.photo, client.name)
        Column {
            Text(client.name, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Avatar(photo: String?, name: String) {
    val bitmap = remember(photo) {
        photo?.let {
            runCatching {
                val bytes = Base64.decode(it, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Surface(Modifier.size(42.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
        else Box(contentAlignment = Alignment.Center) { Text(name.trim().take(1).uppercase()) }
    }
}

private fun photoPreview(context: android.content.Context, uri: Uri): String {
    val bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = minOf(1.0, 384.0 / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1))
        }
    } else {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        requireNotNull(context.contentResolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, options) }
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 768) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        requireNotNull(requireNotNull(context.contentResolver.openInputStream(uri))
            .use { BitmapFactory.decodeStream(it, null, options) })
    }
    return ByteArrayOutputStream().use { output ->
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output))
        Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }
}

@Composable
private fun ClientEditor(client: Client, dismiss: () -> Unit, save: (Client) -> Unit) {
    var name by rememberSaveable(client.id) { mutableStateOf(client.name) }
    var group by rememberSaveable(client.id) { mutableStateOf(moneyInput(client.group)) }
    var personal by rememberSaveable(client.id) { mutableStateOf(moneyInput(client.personal)) }
    var photo by remember(client.id) { mutableStateOf(client.photo) }
    var loading by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            loading = true
            val result = withContext(Dispatchers.IO) { runCatching { photoPreview(context, uri) } }
            result.onSuccess { photo = it }.onFailure {
                Toast.makeText(context, "Не удалось загрузить фото", Toast.LENGTH_SHORT).show()
            }
            loading = false
        }
    }
    val isNewClient = client.name.isBlank()
    val groupAmount = if (isNewClient && group.isEmpty()) 0L else parseMoney(group)
    val personalAmount = if (isNewClient && personal.isEmpty()) 0L else parseMoney(personal)
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (isNewClient) "Новый клиент" else "Клиент") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(photo, name)
                    TextButton(onClick = { gallery.launch("image/*") }, enabled = !loading) {
                        Text(if (loading) "Загрузка…" else "Выбрать фото")
                    }
                    if (photo != null) TextButton(onClick = { photo = null }, enabled = !loading) { Text("Убрать") }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Имя") }, singleLine = true)
                AmountField(group, "Групповая, ₽", clearZeroOnFocus = isNewClient) { group = it }
                AmountField(personal, "Персональная, ₽", clearZeroOnFocus = isNewClient) { personal = it }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
        confirmButton = {
            Button(colors = accentButtonColors(), enabled = !loading && name.isNotBlank() && groupAmount != null && personalAmount != null,
                onClick = { save(client.copy(name = name.trim(), group = groupAmount!!, personal = personalAmount!!, photo = photo)) }) {
                Text("Сохранить")
            }
        })
}

@Composable
private fun AmountField(
    value: String,
    label: String,
    clearZeroOnFocus: Boolean = false,
    onChange: (String) -> Unit
) {
    var wasFocused by remember { mutableStateOf(false) }
    val modifier = if (clearZeroOnFocus) {
        Modifier.onFocusChanged { focus ->
            if (focus.isFocused != wasFocused) {
                wasFocused = focus.isFocused
                if (focus.isFocused && value == "0") onChange("")
                if (!focus.isFocused && value.isEmpty()) onChange("0")
            }
        }
    } else {
        Modifier
    }
    OutlinedTextField(
        value, onChange, modifier = modifier, label = { Text(label) }, singleLine = true,
        isError = value.isNotBlank() && parseMoney(value) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )
}

@Composable
private fun VisitEditor(client: Client, visit: Visit?, dismiss: () -> Unit, save: (Kind, Long) -> Unit) {
    var selectedType by rememberSaveable { mutableIntStateOf(visit?.kind?.ordinal ?: -1) }
    var editingCost by rememberSaveable { mutableStateOf(false) }
    var groupCost by rememberSaveable {
        mutableStateOf(moneyInput(visit?.takeIf { it.kind == Kind.GROUP }?.amount ?: client.group))
    }
    var personalCost by rememberSaveable {
        mutableStateOf(moneyInput(visit?.takeIf { it.kind == Kind.PERSONAL }?.amount ?: client.personal))
    }
    val kind = Kind.entries.getOrNull(selectedType)
    val cost = if (kind == Kind.GROUP) groupCost else personalCost
    val amount = kind?.let { parseMoney(cost) }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(client.name) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Kind.entries.forEach { option ->
                    val optionCost = if (option == Kind.GROUP) groupCost else personalCost
                    FilterChip(
                        selected = kind == option,
                        onClick = { selectedType = option.ordinal },
                        label = {
                            val label = parseMoney(optionCost)?.let { "${option.label} · ${money(it)}" }
                                ?: option.label
                            Text(label)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (editingCost && kind != null) {
                    AmountField(cost, "Стоимость, ₽") {
                        if (kind == Kind.GROUP) groupCost = it else personalCost = it
                    }
                } else {
                    TextButton(onClick = { editingCost = true }, enabled = kind != null) {
                        Text("Изменить стоимость")
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
        confirmButton = {
            Button(
                colors = accentButtonColors(),
                enabled = kind != null && amount != null,
                onClick = { if (kind != null && amount != null) save(kind, amount) }
            ) {
                Text(if (visit == null) "Добавить" else "Сохранить")
            }
        }
    )
}
