package top.mcxiafeng.badger.data

import android.util.Log
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import top.mcxiafeng.badger.network.PlatformNetworkMethods

/** 只读用户所选的 QQ 邮箱通讯录响应。会话、普通通讯录、历史收件人和头像链接全部跳过。 */
internal class QqMailAddressListReader(
    private val reader: JsonReader,
    private val checkActive: () -> Unit,
) {
    private data class Friend(val number: String?, val remark: String?, val groupUid: String?)
    private data class Group(val name: String, val position: Int)

    private val friends = mutableListOf<Friend>()
    private val groups = linkedMapOf<String, Group?>()
    private var source: String? = null
    private var success = false
    private var hasFriendList = false

    fun read(accept: (number: String?, remark: String?, groupId: String?, groupName: String?) -> Unit) {
        fields { key ->
            when (key) {
                "head" -> readHead()
                "body" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) readBody() else reader.skipValue()
                else -> reader.skipValue()
            }
        }
        require(source == ADDRESS_LIST)
        if (!success || !hasFriendList) {
            Log.d(TAG, "邮箱未返回成功的好友列表，成功标志=$success，包含列表=$hasFriendList")
            throw QqImportFileException(QqImportFileError.MAIL_LIST_UNAVAILABLE)
        }
        // 好友可先于分组出现。按原分组表稳定排序，组内仍按来源顺序排列。
        checkActive()
        friends.sortBy { groups[it.groupUid]?.position ?: Int.MAX_VALUE }
        for (friend in friends) {
            checkActive()
            val group = groups[friend.groupUid]
            accept(friend.number, friend.remark, friend.groupUid.takeIf { group != null }, group?.name)
        }
        Log.d(TAG, "已读取 QQ 好友列表，记录=${friends.size}，可用分组=${groups.values.count { it != null }}")
    }

    private fun readHead() = fields { key ->
        when (key) {
            "cgi" -> source = text()
            "ret" -> if (reader.peek() == JsonToken.NUMBER) success = reader.nextString() == SUCCESS else reader.skipValue()
            else -> reader.skipValue()
        }
    }

    private fun readBody() = fields { key ->
        when (key) {
            "qqfriend_list" -> hasFriendList = items(::readFriend)
            "group_list" -> items(::readGroup)
            else -> reader.skipValue()
        }
    }

    private fun readFriend() {
        var marked = false
        var mail: String? = null
        var remark: String? = null
        var group: String? = null
        if (reader.peek() != JsonToken.BEGIN_OBJECT) reader.skipValue() else fields { key ->
            when (key) {
                "is_qqfriend" -> marked = flag()
                "mail" -> mail = singleText()
                "remark" -> remark = text()
                "group" -> group = singleText()
                else -> reader.skipValue()
            }
        }
        // 仅相信好友专表中的明确标记和唯一的标准 QQ 地址。绝不解析 uid、图标、普通邮箱前缀或备注。
        val number = mail?.takeIf { marked && it.endsWith(QQ_DOMAIN, ignoreCase = true) }
            ?.dropLast(QQ_DOMAIN.length)?.takeIf(PlatformNetworkMethods::isValidQqNumber)
        friends.add(Friend(number, remark, group))
    }

    private fun readGroup() {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) return reader.skipValue()
        var uid: String? = null
        var name: String? = null
        var marked = false
        fields { key ->
            when (key) {
                "uid" -> uid = text()
                "name" -> name = text()?.trim()
                "is_qqfriend" -> marked = flag()
                else -> reader.skipValue()
            }
        }
        val id = uid ?: return
        val label = name
        // 重名可通过不同 uid 区分。同一个 uid 指向多个分组时保留好友，取消不可靠的归属。
        groups[id] = if (id !in groups && marked && !label.isNullOrBlank()) Group(label, groups.size) else null
    }

    private fun fields(read: (String) -> Unit) {
        reader.beginObject()
        val seen = mutableSetOf<String>()
        while (reader.hasNext()) {
            checkActive()
            QAuxvFriendImporter.checkLimit(seen.size < QAuxvFriendImporter.MAX_COLUMNS)
            val field = reader.nextName()
            require(seen.add(field))
            read(field)
        }
        reader.endObject()
    }

    private fun items(read: () -> Unit): Boolean {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return false
        }
        var found = false
        fields { key ->
            if (key != "items" || reader.peek() != JsonToken.BEGIN_ARRAY) return@fields reader.skipValue()
            found = true
            var count = 0
            reader.beginArray()
            while (reader.hasNext()) {
                checkActive()
                QAuxvFriendImporter.checkLimit(++count <= QAuxvFriendImporter.MAX_ROWS)
                read()
            }
            reader.endArray()
        }
        return found
    }

    private fun singleText(): String? {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) return skip()
        reader.beginArray()
        val first = if (reader.hasNext()) text() else null
        val ambiguous = reader.hasNext()
        while (reader.hasNext()) {
            checkActive()
            reader.skipValue()
        }
        reader.endArray()
        return first.takeUnless { ambiguous }
    }

    private fun flag(): Boolean = if (reader.peek() == JsonToken.BOOLEAN) reader.nextBoolean() else {
        reader.skipValue()
        false
    }

    private fun text(): String? {
        if (reader.peek() != JsonToken.STRING) return skip()
        val value = reader.nextString()
        QAuxvFriendImporter.checkLimit(value.length <= QAuxvFriendImporter.MAX_FIELD_CHARS)
        return value.takeIf { it.isNotBlank() }
    }

    private fun skip(): String? {
        reader.skipValue()
        return null
    }

    private companion object {
        const val TAG = "QqMailAddressListReaderTester"
        const val ADDRESS_LIST = "xmaddrlogicsvr/addrlist"
        const val SUCCESS = "0"
        const val QQ_DOMAIN = "@qq.com"
    }
}
