package ru.training.tracker

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

private const val MAX_KOPECKS = 999_999_999L

enum class Kind(val label: String) {
    GROUP("Групповая"), PERSONAL("Персональная")
}

data class Client(
    val id: String,
    val name: String,
    val group: Long,
    val personal: Long,
    val photo: String? = null,
    val archived: Boolean = false
) {
    fun rate(kind: Kind) = if (kind == Kind.GROUP) group else personal
}

data class Visit(val day: LocalDate, val client: String, val kind: Kind, val amount: Long)

data class Ledger(val clients: List<Client> = emptyList(), val visits: List<Visit> = emptyList()) {
    fun encode(): ByteArray {
        val people = JSONArray()
        clients.forEach {
            people.put(JSONObject().put("id", it.id).put("name", it.name)
                .put("group", it.group).put("personal", it.personal)
                .put("archived", it.archived).put("photo", it.photo ?: JSONObject.NULL))
        }
        val attendance = JSONArray()
        visits.forEach {
            attendance.put(JSONObject().put("day", it.day.toString()).put("client", it.client)
                .put("kind", it.kind.name).put("amount", it.amount))
        }
        return JSONObject().put("version", 1).put("clients", people).put("visits", attendance)
            .toString().toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): Ledger {
            val root = JSONObject(bytes.decodeToString())
            require(root.getInt("version") == 1)
            val people = root.getJSONArray("clients").objects().map {
                Client(it.getString("id"), it.getString("name"), it.money("group"),
                    it.money("personal"), if (it.isNull("photo")) null else it.getString("photo"),
                    it.getBoolean("archived"))
            }
            val ids = people.map(Client::id).toSet()
            require(ids.size == people.size && people.all { it.id.isNotBlank() && it.name.isNotBlank() })
            val attendance = root.getJSONArray("visits").objects().map {
                Visit(LocalDate.parse(it.getString("day")), it.getString("client"),
                    Kind.valueOf(it.getString("kind")), it.money("amount"))
            }
            require(attendance.all { it.client in ids })
            require(attendance.distinctBy { it.day to it.client }.size == attendance.size)
            return Ledger(people, attendance)
        }

        private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
        private fun JSONObject.money(key: String) =
            get(key).toString().toLong().also { require(it in 0..MAX_KOPECKS) }
    }
}

class LedgerStore(context: Context) {
    private val file = AtomicFile(context.filesDir.resolve("ledger.json"))

    fun load(): Ledger = try {
        Ledger.decode(file.readFully())
    } catch (_: java.io.FileNotFoundException) {
        Ledger()
    }

    fun save(ledger: Ledger) {
        val bytes = ledger.encode()
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}

fun parseMoney(text: String): Long? {
    val value = text.trim().replace(',', '.')
    if (!value.matches(Regex("[0-9]{1,7}(\\.[0-9]{1,2})?"))) return null
    return value.toBigDecimal().movePointRight(2).longValueExact()
}

fun moneyInput(amount: Long) = BigDecimal.valueOf(amount, 2).stripTrailingZeros().toPlainString()

fun money(amount: Long): String = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("ru-RU"))
    .apply { minimumFractionDigits = if (amount % 100 == 0L) 0 else 2 }
    .format(BigDecimal.valueOf(amount, 2))

