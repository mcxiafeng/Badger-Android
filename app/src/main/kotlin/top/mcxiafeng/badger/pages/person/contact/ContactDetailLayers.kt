package top.mcxiafeng.badger.pages.person.contact

import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactFieldDisplay

/** 分享联系方式时使用的文本：姓名、备注和各个字段。 */
internal fun buildContactShareText(contact: Contact?, fields: List<ContactFieldDisplay>): String {
    if (contact == null) return ""
    val sb = StringBuilder()
    sb.appendLine(contact.name)
    if (!contact.note.isNullOrBlank()) {
        sb.appendLine("备注：${contact.note}")
    }
    fields.forEach { field ->
        sb.appendLine("${field.fieldName}：${field.value}")
    }
    return sb.toString().trim()
}

/** 详情页的三个显示层级。[Region] 带着自己的编辑状态，转场退出时不会因为草稿被清空而变空。 */
internal sealed interface DetailLayer {
    val depth: Int

    data object Content : DetailLayer {
        override val depth = DETAIL_DEPTH
    }

    data object Species : DetailLayer {
        override val depth = OVERLAY_DEPTH
    }

    class Region(
        val state: ContactLocalFieldsState,
        val draft: LocalFieldDraft,
        val editor: ContactLocalFieldsViewModel,
    ) : DetailLayer {
        override val depth = OVERLAY_DEPTH
    }
}

private const val DETAIL_DEPTH = 0
private const val OVERLAY_DEPTH = 1
