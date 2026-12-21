package top.mcxiafeng.badger.data

import android.util.Log
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException

/** 关系状态只用于辨认好友。group 仅来自带明确字段名的文件。 */
data class QAuxvFriendEntry(
    val uin: Long,
    val displayName: String,
    val rawRemark: String?,
    val rawNick: String?,
    val status: Int,
    val group: QqSourceGroup? = null,
) {
    val statusLabel: String
        get() = when (status) {
            0 -> "错误数据"
            1 -> "保留"
            2 -> "陌生人"
            3 -> "历史好友"
            4 -> "互为好友"
            5 -> "我加对方"
            6 -> "对方加我"
            7 -> "黑名单"
            else -> "未知($status)"
        }
}

/** QQ 邮箱通讯录、QAuxv 数组和 CSV 共用字段校验、去重、冲突排除与分组处理。 */
object QAuxvFriendImporter {
    private const val TAG = "QAuxvFriendImporterTester"
    private const val MIN_QAUXV_COLUMNS = 3
    private const val UNSPECIFIED_STATUS = 0
    internal const val MAX_COLUMNS = 128
    internal const val MAX_FIELD_CHARS = 4_096
    internal const val MAX_ROWS = 20_000

    internal data class Parsed(val entries: List<QAuxvFriendEntry>, val report: QqSourceReport)

    private enum class Field { UIN, REMARK, NICK, STATUS, GROUP_NAME, GROUP_ID }

    private val qauxvColumns = listOf(Field.UIN, Field.REMARK, Field.NICK, Field.STATUS)

    private fun field(name: String): Field? = when (name.trim().lowercase()) {
        "uin", "qq", "qq号", "qq号码" -> Field.UIN
        "remark", "备注" -> Field.REMARK
        "nick", "昵称" -> Field.NICK
        "status", "关系状态" -> Field.STATUS
        "group", "groupname", "group_name", "分组", "分组名称" -> Field.GROUP_NAME
        "groupid", "group_id", "groupkey", "group_key", "分组id" -> Field.GROUP_ID
        else -> null
    }

    fun parse(content: String): List<QAuxvFriendEntry> = parseWithReport(content).entries

    /** 文件与在线拉取共用：没有任何有效记录却存在无效记录时，视为无法识别的内容。 */
    internal fun parseValidated(content: String, checkActive: () -> Unit = {}): Parsed {
        val result = parseWithReport(content, checkActive)
        if (result.entries.isEmpty() && result.report.conflictingUins == 0 && result.report.invalidRows > 0) {
            throw QqImportFileException(QqImportFileError.INVALID_FORMAT)
        }
        return result
    }

    internal fun parseWithReport(content: String, checkActive: () -> Unit = {}): Parsed {
        val text = content.removePrefix("\uFEFF").trimStart()
        require(text.isNotEmpty() && '\u0000' !in text)
        val rows = Records()
        val mailResponse = text.startsWith('{')
        if (mailResponse || text.startsWith('[')) parseJson(text, rows, checkActive)
        else parseCsv(text, rows, checkActive)
        checkActive()
        return rows.finish(mailResponse)
    }

    private fun parseJson(text: String, rows: Records, checkActive: () -> Unit) {
        try {
            JsonReader(text.reader()).use { reader ->
                reader.setStrictness(Strictness.STRICT)
                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                    QqMailAddressListReader(reader, checkActive).read { number, remark, groupId, groupName ->
                        rows.add(mapOf(Field.UIN to number, Field.REMARK to remark,
                            Field.GROUP_ID to groupId, Field.GROUP_NAME to groupName))
                    }
                } else {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        checkActive()
                        rows.add(reader.readRecord())
                    }
                    reader.endArray()
                }
                require(reader.peek() == JsonToken.END_DOCUMENT)
            }
        } catch (error: IOException) {
            // JsonReader 的异常信息可能含原字段或文件内容。
            Log.e(TAG, "Malformed friend JSON (${error.javaClass.simpleName})")
            throw IllegalArgumentException("Invalid friend JSON")
        }
    }

    private fun JsonReader.readRecord(): Map<Field, String?>? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        beginObject()
        val values = mutableMapOf<Field, String?>()
        var valid = true
        while (hasNext()) {
            val key = field(nextName())
            when {
                key == null -> skipValue()
                key in values -> {
                    valid = false
                    skipValue()
                }
                peek() == JsonToken.NULL -> {
                    nextNull()
                    values[key] = null
                }
                peek() == JsonToken.NUMBER && key == Field.GROUP_NAME -> {
                    // 单独的数字组号没有展示名，保留为无组记录。
                    skipValue()
                    values[key] = null
                }
                peek() == JsonToken.STRING || peek() == JsonToken.NUMBER -> {
                    // 直接取十进制文本，禁止 asLong 将小数、指数或溢出值截断成其他人的号码。
                    values[key] = nextString()
                }
                else -> {
                    valid = false
                    skipValue()
                }
            }
        }
        endObject()
        return values.takeIf { valid }
    }

    private fun parseCsv(text: String, rows: Records, checkActive: () -> Unit) {
        var header: List<Field?>? = null
        var first = true
        for (fields in csvRecords(text)) {
            checkActive()
            if (fields.size == 1 && fields.single().isBlank()) continue
            if (first) {
                first = false
                header = csvHeader(fields)
                if (header != null) continue
            }
            val invalidWidth = if (header == null) fields.size < MIN_QAUXV_COLUMNS else fields.size > header.size
            if (invalidWidth) {
                rows.add(null)
                continue
            }
            val values = mutableMapOf<Field, String?>()
            (header ?: qauxvColumns).forEachIndexed { index, key ->
                if (key != null) values[key] = fields.getOrNull(index)?.takeIf { it.isNotBlank() }
            }
            rows.add(values)
        }
    }

    private val otherIdentityColumns = setOf(
        "id", "uid", "userid", "openid", "unionid", "email", "phone", "mobile",
        "邮箱", "电子邮箱", "手机号", "手机号码", "电话", "电话号码",
    )
    private val knownRelationCodes = 0..7

    private fun csvHeader(fields: List<String>): List<Field?>? {
        val first = fields.first().trim()
        if (first.toLongOrNull() != null || first.isNotEmpty() && first.all { it in '0'..'9' }) return null

        val columns = fields.map(::field)
        val identities = fields.map { it.trim().lowercase().filter(Char::isLetterOrDigit) in otherIdentityColumns }
        if (columns.first() != null || identities.any { it }) {
            // 其他身份列只可忽略。必须能确定首列、唯一 QQ 列和整行的表头方向，不能回退到位置解析。
            val recognized = columns.filterNotNull()
            require(columns.first() != null || identities.first())
            require(Field.UIN in recognized && recognized.distinct().size == recognized.size)
            require(fields.none { it.trim().toLongOrNull() != null })
            Log.d(TAG, "Using explicit friend columns")
            return columns
        }

        // 首号损坏时，只接受完整的旧四列记录。备注或昵称里的 QQ 字样不改变号码列。
        require(fields.size == qauxvColumns.size)
        val status = fields[qauxvColumns.indexOf(Field.STATUS)].trim().toIntOrNull()
        require(status != null && status in knownRelationCodes)
        require(columns.indices.none { columns[it] == Field.UIN && !fields[it].trim().equals("qq", ignoreCase = true) })
        Log.d(TAG, "Keeping positional columns after a damaged first record")
        return null
    }

    internal fun splitCsvLine(line: String): List<String> = csvRecords(line).single()

    /** 仅在引号外切分记录，保留引号内的 CR、LF、逗号和转义双引号。 */
    private fun csvRecords(text: String): Sequence<List<String>> = sequence {
        var fields = mutableListOf<String>()
        val value = StringBuilder()
        var quoted = false
        var closed = false
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            when {
                quoted && char != '"' -> value.append(char)
                quoted && text.getOrNull(index) == '"' -> {
                    value.append('"')
                    index++
                }
                quoted -> {
                    quoted = false
                    closed = true
                }
                char == ',' || char == '\r' || char == '\n' -> {
                    fields.add(value.toString())
                    value.clear()
                    closed = false
                    if (char == ',') {
                        checkLimit(fields.size < MAX_COLUMNS)
                    } else {
                        yield(fields)
                        fields = mutableListOf()
                        if (char == '\r' && text.getOrNull(index) == '\n') index++
                    }
                }
                char == '"' -> {
                    require(!closed && value.isEmpty())
                    quoted = true
                }
                closed -> require(char == ' ' || char == '\t')
                else -> value.append(char)
            }
            checkLimit(value.length <= MAX_FIELD_CHARS)
        }
        require(!quoted)
        fields.add(value.toString())
        yield(fields)
    }

    internal fun checkLimit(withinLimit: Boolean) {
        if (!withinLimit) throw QqImportFileException(QqImportFileError.TOO_LARGE)
    }

    private class Records {
        private val entries = mutableListOf<QAuxvFriendEntry>()
        private var invalid = 0

        fun add(values: Map<Field, String?>?) {
            checkLimit(entries.size + invalid < MAX_ROWS)
            val record = values?.let(::toEntry)
            if (record != null) entries.add(record) else invalid++
        }

        fun finish(mailResponse: Boolean): Parsed {
            var duplicates = 0
            var conflicts = 0
            val groups = mutableMapOf<String, String>()
            val unique = entries.groupBy { it.uin }.values.mapNotNull { sameNumber ->
                val first = sameNumber.first()
                if (sameNumber.any { it.rawRemark != first.rawRemark || it.rawNick != first.rawNick || it.group != first.group }) {
                    conflicts++
                    return@mapNotNull null
                }
                first.group?.let { group ->
                    val previous = groups.put(group.key, group.name)
                    require(previous == null || previous == group.name)
                }
                duplicates += sameNumber.size - 1
                // 状态只辅助辨认。记录间不一致时沿用缺失状态，选择页不显示关系提示。
                if (sameNumber.all { it.status == first.status }) first else first.copy(status = UNSPECIFIED_STATUS)
            }
            Log.d(TAG, "Parsed rows=${unique.size}, duplicates=$duplicates, conflicts=$conflicts, invalid=$invalid")
            val report = QqSourceReport(duplicates, conflicts, invalid,
                mailGroupCount = groups.size.takeIf { mailResponse },
                ungroupedFriends = if (mailResponse) unique.count { it.group == null } else 0)
            return Parsed(unique, report)
        }
    }

    private fun toEntry(values: Map<Field, String?>): QAuxvFriendEntry? {
        for (value in values.values) {
            if (value == null) continue
            checkLimit(value.length <= MAX_FIELD_CHARS)
            if ('\u0000' in value || value.any { it.isSurrogate() } && !Charsets.UTF_8.newEncoder().canEncode(value)) return null
        }
        val number = values[Field.UIN]?.trim() ?: return null
        if (number.any { it !in '0'..'9' }) return null
        val uin = number.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val remark = values[Field.REMARK]
        val nick = values[Field.NICK]
        val displayName = remark?.takeIf { it.isNotBlank() } ?: nick?.takeIf { it.isNotBlank() } ?: uin.toString()
        val status = values[Field.STATUS]?.trim()?.toIntOrNull() ?: UNSPECIFIED_STATUS
        val group = values[Field.GROUP_NAME]?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            val id = values[Field.GROUP_ID]?.trim()?.takeIf { it.isNotEmpty() }
            QqSourceGroup(key = if (id == null) "name:$name" else "id:$id", name = name)
        }
        return QAuxvFriendEntry(uin, displayName, remark, nick, status, group)
    }
}
