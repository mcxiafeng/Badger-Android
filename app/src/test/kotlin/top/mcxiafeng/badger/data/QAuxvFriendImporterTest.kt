package top.mcxiafeng.badger.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import java.io.ByteArrayInputStream

/** 使用合成输入验证解析、去重和系统文件授权边界。 */
class QAuxvFriendImporterTest {

    // ========== JSON ==========

    @Test
    fun parse_jsonEmptyArray_returnsEmpty() {
        val result = QAuxvFriendImporter.parse("[]")
        assertThat(result).isEmpty()
    }

    @Test
    fun parse_jsonNormal4Entries_returns4() {
        val json = """
            [
              {"uin":10001,"remark":"小明","nick":"Ming","status":4},
              {"uin":10002,"remark":"小红","nick":"Hong","status":3},
              {"uin":10003,"remark":"","nick":"Wang","status":5},
              {"uin":10004,"remark":null,"nick":"Li","status":6}
            ]
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(json)
        assertThat(result).hasSize(4)
        assertThat(result[0].displayName).isEqualTo("小明")
        assertThat(result[0].uin).isEqualTo(10001L)
        assertThat(result[0].status).isEqualTo(4)
        // 空 remark 回退 nick
        assertThat(result[2].displayName).isEqualTo("Wang")
        // null remark 回退 nick
        assertThat(result[3].displayName).isEqualTo("Li")
    }

    @Test
    fun parse_jsonRemarkAndNickBothBlank_usesUin() {
        val json = """[{"uin":123456,"remark":"","nick":"","status":4}]"""
        val result = QAuxvFriendImporter.parse(json)
        assertThat(result).hasSize(1)
        assertThat(result[0].displayName).isEqualTo("123456")
    }

    @Test
    fun parse_jsonBroken_throwsIllegalArgument() {
        try {
            QAuxvFriendImporter.parse("[{bad json")
            error("should have thrown")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun parse_jsonStatusAllValues_preserved() {
        val json = """
            [
              {"uin":1,"remark":"a","nick":"a","status":0},
              {"uin":2,"remark":"b","nick":"b","status":1},
              {"uin":3,"remark":"c","nick":"c","status":2},
              {"uin":4,"remark":"d","nick":"d","status":3},
              {"uin":5,"remark":"e","nick":"e","status":4},
              {"uin":6,"remark":"f","nick":"f","status":5},
              {"uin":7,"remark":"g","nick":"g","status":6},
              {"uin":8,"remark":"h","nick":"h","status":7}
            ]
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(json)
        // 全部 8 条都应保留（按用户决策 status 不参与过滤）
        assertThat(result).hasSize(8)
        assertThat(result.map { it.status }.toSet()).isEqualTo(setOf(0, 1, 2, 3, 4, 5, 6, 7))
    }

    @Test
    fun parse_jsonZeroUin_skipped() {
        val json = """[{"uin":0,"remark":"a","nick":"a","status":4},{"uin":1,"remark":"b","nick":"b","status":4}]"""
        val result = QAuxvFriendImporter.parse(json)
        assertThat(result).hasSize(1)
        assertThat(result[0].uin).isEqualTo(1L)
    }

    @Test
    fun parse_jsonNegativeUin_skipped() {
        val json = """[{"uin":-5,"remark":"a","nick":"a","status":4},{"uin":1,"remark":"b","nick":"b","status":4}]"""
        val result = QAuxvFriendImporter.parse(json)
        assertThat(result).hasSize(1)
        assertThat(result[0].uin).isEqualTo(1L)
    }

    @Test
    fun parse_jsonMalformedElement_skipped() {
        // 第二条缺 status 字段（asInt 默认 0）；其他都正常
        val json = """
            [
              {"uin":1,"remark":"a","nick":"a","status":4},
              {"uin":2,"remark":"b","nick":"b"}
            ]
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(json)
        assertThat(result).hasSize(2)
    }

    // ========== CSV ==========

    @Test
    fun parse_csvNoEscape_3Lines() {
        val csv = """
            10001,小明,Ming,4
            10002,小红,Hong,3
            10003,,Wang,5
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(3)
        assertThat(result[0].displayName).isEqualTo("小明")
        assertThat(result[2].displayName).isEqualTo("Wang")
    }

    @Test
    fun parse_csvCrlfLineEndings_normalized() {
        val csv = "10001,小明,Ming,4\r\n10002,小红,Hong,3\r\n"
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(2)
    }

    @Test
    fun parse_csvQuotedFieldWithComma() {
        // 字段包含逗号时按 csvenc 规则被双引号包裹
        val csv = """10001,"张三,三",Zhangsan,4"""
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].displayName).isEqualTo("张三,三")
        assertThat(result[0].rawNick).isEqualTo("Zhangsan")
    }

    @Test
    fun parse_csvQuotedFieldWithEscapedDoubleQuote() {
        // 字段含双引号时：字段被双引号包裹，内部 " 写成 ""
        // 字段内容是一个双引号字符 -> 包裹后为 """"，前面加 uin 和逗号 -> 完整字符串 10001,"""",Alice,4
        // 原始字符串无法表达 """，故用普通字符串 + \"
        val csv = "10001,\"\"\"\",Alice,4"
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].rawRemark).isEqualTo("\"")
    }

    @Test
    fun parse_csvQuotedFieldWithSpace() {
        // csvenc: 字段含空格也要 quote
        val csv = """10001," hello ",nick,4"""
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].rawRemark).isEqualTo(" hello ")
    }

    @Test
    fun parse_csvEmptyLines_skipped() {
        val csv = """

            10001,小明,Ming,4

            10002,小红,Hong,3

        """.trimIndent()
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(2)
    }

    @Test
    fun parse_csvNonNumericUin_skipped() {
        val csv = """
            abc,小明,Ming,4
            10002,小红,Hong,3
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].uin).isEqualTo(10002L)
    }

    @Test
    fun parse_csvZeroUin_skipped() {
        val csv = """
            0,小明,Ming,4
            10002,小红,Hong,3
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].uin).isEqualTo(10002L)
    }

    @Test
    fun parse_csvInsufficientColumns_skipped() {
        val csv = """
            10001,小明
            10002,小红,Hong,3
        """.trimIndent()
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].uin).isEqualTo(10002L)
    }

    @Test
    fun parse_csvRemarkBlankNickBlank_usesUin() {
        val csv = "10001,,,4"
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].displayName).isEqualTo("10001")
    }

    @Test
    fun parse_csvMissingStatusColumn_defaultsTo0() {
        val csv = "10001,小明,Ming"
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
        assertThat(result[0].status).isEqualTo(0)
    }

    @Test
    fun parse_csvAutoSniffNotJson() {
        // 既不是 '[' 开头又不是 JSON
        val csv = "10001,小明,Ming,4"
        val result = QAuxvFriendImporter.parse(csv)
        assertThat(result).hasSize(1)
    }

    @Test
    fun csvQuotedNewlinesAndEscapes_doNotCreateExtraFriends() {
        val csv = "\uFEFF10001,\"一行\r\n10002,\"\"二行\"\"\",甲,4,未知列\r10003,,乙,3"
        val parsed = QAuxvFriendImporter.parseWithReport(csv)
        assertThat(parsed.entries.map { it.uin }).containsExactly(10001L, 10003L).inOrder()
        assertThat(parsed.entries.first().rawRemark).isEqualTo("一行\r\n10002,\"二行\"")
        assertThat(parsed.entries.mapNotNull { it.group }).isEmpty()
        assertThat(parsed.report).isEqualTo(QqSourceReport())
    }

    @Test
    fun damagedFirstRecordCannotTurnNicknameIntoTheAccountColumn() {
        val parsed = QAuxvFriendImporter.parseWithReport("bad,备注,QQ,4\n10001,甲,20002,4")
        val friend = parsed.entries.single()
        assertThat(friend.uin).isEqualTo(10001L)
        assertThat(friend.rawRemark).isEqualTo("甲")
        assertThat(friend.rawNick).isEqualTo("20002")
        assertThat(parsed.report).isEqualTo(QqSourceReport(invalidRows = 1))
        assertThrows(IllegalArgumentException::class.java) {
            QAuxvFriendImporter.parse("bad,备注,QQ\n10001,甲,20002")
        }
    }

    @Test
    fun ambiguousThreeColumnRecord_neverPromotesNumericNicknameToQq() {
        listOf("bad,分组,QQ", "bad,关系状态,QQ", "bad,QQ,分组").forEach { first ->
            assertThrows(IllegalArgumentException::class.java) {
                QAuxvFriendImporter.parse("$first\n10001,甲,20002")
            }
        }
    }

    @Test
    fun competingIdentityColumns_neverTreatOpenIdAsPositionalQq() {
        listOf("OpenID,QQ号,昵称,2026", "OpenID,QQ号,昵称,4").forEach { first ->
            assertThrows(IllegalArgumentException::class.java) {
                QAuxvFriendImporter.parse("$first\n10001,20002,甲,4")
            }
        }
        val parsed = QAuxvFriendImporter.parseWithReport("OpenID,QQ号,昵称,分组\n10001,20002,甲,同学")
        val friend = parsed.entries.single()
        assertThat(friend.uin).isEqualTo(20002L)
        assertThat(friend.rawRemark).isNull()
        assertThat(friend.rawNick).isEqualTo("甲")
        assertThat(friend.group?.name).isEqualTo("同学")
        assertThat(parsed.report).isEqualTo(QqSourceReport())
    }

    @Test
    fun differentStatusesMergeWithoutAHintButNicknameAndGroupConflictsStillExcludeTheNumber() {
        val parsed = QAuxvFriendImporter.parseWithReport("""
            备注,QQ号,昵称,关系状态,分组
            甲,10001,One,3,同学
            甲,10001,One,4,同学
            乙,10002,Two,3,同学
            乙,10002,Other,4,同学
            丙,10003,Three,3,同学
            丙,10003,Three,4,同事
        """.trimIndent())
        val friend = parsed.entries.single()
        assertThat(friend.uin).isEqualTo(10001L)
        assertThat(friend.status).isEqualTo(0)
        assertThat(friend.group?.name).isEqualTo("同学")
        assertThat(parsed.report).isEqualTo(QqSourceReport(duplicateRows = 1, conflictingUins = 2))
    }

    @Test
    fun namedCsv_countMergedRowsAndExcludeWholeConflictingNumbers() {
        val csv = """
            备注,QQ号,昵称,关系状态,分组
            甲,890001,One,4,同学
            乙,890002,Two,3,同学
            丙,890003,Three,4,同事
            丁,890004,Four,4,同事
            ,890005,Five,4,
            甲,890001,One,4,同学
            戊,890006,Six,4,同事
            戊,890006,Six,4,同学
            无效,890007@qq.com,Seven,4,同学
        """.trimIndent()
        val parsed = QAuxvFriendImporter.parseWithReport(csv)
        assertThat(parsed.entries.map { it.uin }).containsExactlyElementsIn(890001L..890005L).inOrder()
        assertThat(parsed.entries.map { it.group?.name }).containsExactly("同学", "同学", "同事", "同事", null).inOrder()
        assertThat(parsed.entries.last().displayName).isEqualTo("Five")
        assertThat(parsed.report).isEqualTo(QqSourceReport(duplicateRows = 1, conflictingUins = 1, invalidRows = 1))
    }

    @Test
    fun jsonExplicitGroupIds_disambiguateNamesAndNeverInferFromOtherFields() {
        val json = """[
            {"uin":"91","groupId":1,"groupName":"朋友"},
            {"uin":92,"group_id":2,"group_name":"朋友"},
            {"uin":93,"groupId":1,"groupName":"朋友"},
            {"uin":94,"groupId":3,"status":4},
            {"uin":95,"group":4},
            {"nick":"96","openid":"96","email":"96@qq.com","status":4},
            {"uin":97,"qq":98}
        ]"""
        val parsed = QAuxvFriendImporter.parseWithReport("\uFEFF$json")
        val groups = parsed.entries.map { it.group }
        assertThat(groups[0]?.name).isEqualTo("朋友")
        assertThat(groups[1]?.name).isEqualTo("朋友")
        assertThat(groups[0]?.key).isNotEqualTo(groups[1]?.key)
        assertThat(groups[0]).isEqualTo(groups[2])
        assertThat(groups.drop(3)).containsExactly(null, null)
        assertThat(parsed.report.invalidRows).isEqualTo(2)
    }

    @Test
    fun integerParsing_rejectsTruncationAndOverflowWithoutDroppingNeighbours() {
        val json = """[
            {"uin":1.2},{"uin":1e3},{"uin":9223372036854775808},{"uin":"+1"},
            {"uin":"１２３"},{"uin":"234@qq.com"},{"uin":9223372036854775807}
        ]"""
        val parsed = QAuxvFriendImporter.parseWithReport(json)
        assertThat(parsed.entries.single().uin).isEqualTo(Long.MAX_VALUE)
        assertThat(parsed.report.invalidRows).isEqualTo(6)
        val csv = "9223372036854775808,,,4\n1e2,,,3\n100,,,3"
        assertThat(QAuxvFriendImporter.parse(csv).single().uin).isEqualTo(100L)
    }

    @Test
    fun invalidStructureOrAmbiguousHeader_neverReturnsPartialSelection() {
        listOf(
            "10001,one,,4\n10002,\"broken,,4",
            "uin,QQ号,分组\n10001,10002,同学",
            "openid,邮箱,昵称\n10001,10001@qq.com,甲",
            "uin,groupId,groupName\n10001,a,同学\n10002,a,同事",
            """[{"uin":10001}] garbage""",
            """[{"uin":10001},]""",
        ).forEach { input ->
            assertThrows(IllegalArgumentException::class.java) { QAuxvFriendImporter.parse(input) }
        }
    }

    @Test
    fun rowBudget_countsInvalidAndDuplicateRowsBeforeMerging() {
        val input = "0,,,3\n".repeat(QAuxvFriendImporter.MAX_ROWS - 1) + "10001,,,4\n10001,,,4"
        val error = assertThrows(QqImportFileException::class.java) { QAuxvFriendImporter.parse(input) }
        assertThat(error.reason).isEqualTo(QqImportFileError.TOO_LARGE)
    }

    // ========== splitCsvLine 单元 ==========

    @Test
    fun splitCsvLine_simple() {
        val r = QAuxvFriendImporter.splitCsvLine("a,b,c")
        assertThat(r).containsExactly("a", "b", "c").inOrder()
    }

    @Test
    fun splitCsvLine_quoted() {
        val r = QAuxvFriendImporter.splitCsvLine("\"a,b\",c")
        assertThat(r).containsExactly("a,b", "c").inOrder()
    }

    @Test
    fun splitCsvLine_escapedQuote() {
        val r = QAuxvFriendImporter.splitCsvLine("\"a\"\"b\",c")
        assertThat(r).containsExactly("a\"b", "c").inOrder()
    }

    @Test
    fun splitCsvLine_emptyFields() {
        val r = QAuxvFriendImporter.splitCsvLine(",,")
        assertThat(r).containsExactly("", "", "").inOrder()
    }

    private class SelectedFile {
        val uri = mockk<Uri>()
        val resolver = mockk<ContentResolver>()
        val scope = AccountScope.local("test")
        var active = scope
        private val context = mockk<Context>()
        private val store = mockk<AccountStore>()
        private val source = QqImportFileSource(context, scope, store)

        init {
            every { uri.scheme } returns ContentResolver.SCHEME_CONTENT
            every { context.contentResolver } returns resolver
            every { store.current() } answers { active }
            every { resolver.query(uri, any(), null, null, null) } returns null
        }

        fun read() = runBlocking { source.read(uri) }

        fun failure(): QqImportFileError = assertThrows(QqImportFileException::class.java) { read() }.reason
    }

    @Test
    fun readContentUri_hasFixedScopeDisplayNameAndFreshBatchOnReselection() {
        val file = SelectedFile()
        val cursor = mockk<Cursor>(relaxUnitFun = true)
        every { cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME) } returns 0
        every { cursor.moveToFirst() } returns true
        every { cursor.getString(0) } returns "好友.txt"
        every { file.resolver.query(file.uri, any(), null, null, null) } returns cursor
        every { file.resolver.openInputStream(file.uri) } answers {
            "\uFEFF[{\"uin\":91,\"nick\":\"甲\"},{\"uin\":91,\"nick\":\"甲\"}]".byteInputStream()
        }
        val first = file.read()
        assertThat(first.scopeKey).isEqualTo(file.scope.key)
        assertThat(first.fileName).isEqualTo("好友.txt")
        assertThat(first.entries.single().displayName).isEqualTo("甲")
        assertThat(first.report.duplicateRows).isEqualTo(1)
        assertThat(file.read().batchId).isNotEqualTo(first.batchId)
        verify(exactly = 2) { cursor.close() }
    }

    private fun mailResponse(friends: String, groups: String = "", ret: Int = 0) = """
        {"param":{"sid":"fixture-session","nonce":"fixture-nonce"},
         "body":{
           "addr_list":{"items":[{"is_qqfriend":true,"mail":["50001@qq.com"]}]},
           "history_list":{"items":[{"mail":["50002@qq.com"]}]},
           "qqfriend_list":{"items":[$friends]},
           "group_list":{"items":[$groups]}},
         "head":{"cgi":"xmaddrlogicsvr/addrlist","ret":$ret}}
    """.trimIndent()

    @Test
    fun qqMailFileUsesExplicitFriendsAndGroupUidsWithoutRetainingSessionOrInventingNicknames() {
        val content = mailResponse("""
            {"mail":["60001@qq.com"],"group":["group-b"],"is_qqfriend":true,"remark":"备注(原文)"},
            {"mail":["60002@qq.com"],"group":["group-a"],"is_qqfriend":true,"remark":"小树🌲"},
            {"mail":["60003@qq.com"],"group":["group-a"],"is_qqfriend":true}
        """, """
            {"uid":"group-a","groupid":21,"name":"同名组","is_qqfriend":true},
            {"uid":"group-b","groupid":22,"name":"同名组","is_qqfriend":true}
        """)
        val file = SelectedFile()
        every { file.resolver.openInputStream(file.uri) } answers { ("\uFEFF" + content).byteInputStream() }
        val result = file.read()
        assertThat(result.entries.map { it.uin }).containsExactly(60002L, 60003L, 60001L).inOrder()
        assertThat(result.entries.map { it.displayName }).containsExactly("小树🌲", "60003", "备注(原文)").inOrder()
        assertThat(result.entries.map { it.rawNick }.all { it == null }).isTrue()
        assertThat(result.entries.map { it.group?.key }).containsExactly("id:group-a", "id:group-a", "id:group-b").inOrder()
        assertThat(result.report).isEqualTo(QqSourceReport(mailGroupCount = 2))
        assertThat(result.toString()).doesNotContain("fixture-")
        assertThat(result.toString()).doesNotContain("@qq.com")
    }

    @Test
    fun qqMailRejectsUnmarkedAmbiguousAndNonCanonicalAddresses() {
        val parsed = QAuxvFriendImporter.parseWithReport(mailResponse("""
            {"is_qqfriend":true,"mail":["60001@QQ.COM"]},
            {"mail":["60002@qq.com"]},
            {"is_qqfriend":false,"mail":["60003@qq.com"]},
            {"is_qqfriend":"true","mail":["60004@qq.com"]},
            {"is_qqfriend":true,"mail":["60005@qq.com","60006@qq.com"]},
            {"is_qqfriend":true,"mail":["60007@qq.com.example.org"]},
            {"is_qqfriend":true,"mail":["60008@qzone.qq.com"]},
            {"is_qqfriend":true,"mail":["alias@qq.com"],"uid":"60009","remark":"60009"},
            {"is_qqfriend":true,"mail":["00001@qq.com"]},
            {"is_qqfriend":true,"mail":["１２３４５@qq.com"]},
            {"is_qqfriend":true,"icon":"/info/geticon?addr=60010@qq.com"}
        """))
        assertThat(parsed.entries.single().uin).isEqualTo(60001L)
        assertThat(parsed.report).isEqualTo(QqSourceReport(invalidRows = 10, mailGroupCount = 0, ungroupedFriends = 1))
    }

    @Test
    fun qqMailUnresolvedGroupsKeepFriendsAndUseCommonDuplicateAndConflictRules() {
        val parsed = QAuxvFriendImporter.parseWithReport(mailResponse("""
            {"is_qqfriend":true,"mail":["60001@qq.com"],"group":["missing"]},
            {"is_qqfriend":true,"mail":["60002@qq.com"],"group":["x","y"]},
            {"is_qqfriend":true,"mail":["60003@qq.com"],"group":["x"]},
            {"is_qqfriend":true,"mail":["60004@qq.com"],"group":["y"]},
            {"is_qqfriend":true,"mail":["60004@qq.com"],"group":["y"]},
            {"is_qqfriend":true,"mail":["60005@qq.com"],"remark":"一"},
            {"is_qqfriend":true,"mail":["60005@qq.com"],"remark":"二"}
        """, """
            {"uid":"x","name":"同事","is_qqfriend":true},
            {"uid":"x","name":"同学","is_qqfriend":true},
            {"uid":"y","name":"邮箱分组","is_qqfriend":false}
        """))
        assertThat(parsed.entries).hasSize(4)
        assertThat(parsed.entries.all { it.group == null }).isTrue()
        assertThat(parsed.report).isEqualTo(QqSourceReport(1, 1, 0, mailGroupCount = 0, ungroupedFriends = 4))
    }

    @Test
    fun qqMailErrorOrIncompleteEnvelopeCannotMasqueradeAsAnEmptyListOrCommitPartialData() {
        val file = SelectedFile()
        val row = """{"is_qqfriend":true,"mail":["60001@qq.com"]}"""
        val failed = mailResponse(row, ret = 1)
        every { file.resolver.openInputStream(file.uri) } answers { failed.byteInputStream() }
        assertThat(file.failure()).isEqualTo(QqImportFileError.MAIL_LIST_UNAVAILABLE)
        val absent = mailResponse(row).replace("qqfriend_list", "other_list")
        every { file.resolver.openInputStream(file.uri) } answers { absent.byteInputStream() }
        assertThat(file.failure()).isEqualTo(QqImportFileError.MAIL_LIST_UNAVAILABLE)
        val valid = mailResponse(row)
        listOf(valid.replace("addrlist", "not-an-address-list"), valid + "[]", valid.dropLast(1),
            valid.replace("\"ret\":0", "\"ret\":1,\"ret\":0")).forEach { malformed ->
            every { file.resolver.openInputStream(file.uri) } answers { malformed.byteInputStream() }
            assertThat(file.failure()).isEqualTo(QqImportFileError.INVALID_FORMAT)
        }
        assertThat(QAuxvFriendImporter.parse(mailResponse(""))).isEmpty()
        assertThrows(CancellationException::class.java) {
            QAuxvFriendImporter.parseWithReport(valid) { throw CancellationException() }
        }
    }

    @Test
    fun readContentUri_enforcesActualByteLimitAndStrictUtf8() {
        val file = SelectedFile()
        val content = """[{"uin":10001,"remark":"甲"}]""".toByteArray()
        val bytes = ByteArray(QqImportFileSource.MAX_BYTES) { ' '.code.toByte() }
        content.copyInto(bytes)
        every { file.resolver.openInputStream(file.uri) } returns bytes.inputStream()
        assertThat(file.read().entries.single().displayName).isEqualTo("甲")
        every { file.resolver.openInputStream(file.uri) } returns (bytes + ' '.code.toByte()).inputStream()
        assertThat(file.failure()).isEqualTo(QqImportFileError.TOO_LARGE)
        every { file.resolver.openInputStream(file.uri) } returns (content + 0xC3.toByte()).inputStream()
        assertThat(file.failure()).isEqualTo(QqImportFileError.INVALID_FORMAT)
        every { file.resolver.openInputStream(file.uri) } returns "10001,\"broken".byteInputStream()
        assertThat(file.failure()).isEqualTo(QqImportFileError.INVALID_FORMAT)
    }

    @Test
    fun readContentUri_rejectsUntrustedSchemeAndKeepsCancellationDistinctFromDenial() {
        val file = SelectedFile()
        every { file.uri.scheme } returns ContentResolver.SCHEME_FILE
        assertThat(file.failure()).isEqualTo(QqImportFileError.UNREADABLE)
        verify(exactly = 0) { file.resolver.openInputStream(any()) }
        every { file.uri.scheme } returns ContentResolver.SCHEME_CONTENT
        every { file.resolver.openInputStream(file.uri) } throws SecurityException()
        assertThat(file.failure()).isEqualTo(QqImportFileError.UNREADABLE)
        every { file.resolver.openInputStream(file.uri) } throws CancellationException()
        assertThrows(CancellationException::class.java) { file.read() }
    }

    @Test
    fun readContentUri_changedScopeDuringRead_discardsDataAndClosesStream() {
        val file = SelectedFile()
        val stream = object : ByteArrayInputStream("10001,,,4".toByteArray()) {
            var closed = false

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                file.active = AccountScope.local("other")
                return super.read(buffer, offset, length)
            }

            override fun close() {
                closed = true
                super.close()
            }
        }
        every { file.resolver.openInputStream(file.uri) } returns stream
        assertThat(file.failure()).isEqualTo(QqImportFileError.SCOPE_CHANGED)
        assertThat(stream.closed).isTrue()
    }

    // ========== statusLabel ==========

    @Test
    fun entry_statusLabel_chineseMapping() {
        val cases = mapOf(
            0 to "错误数据",
            3 to "历史好友",
            4 to "互为好友",
            5 to "我加对方",
            6 to "对方加我",
            7 to "黑名单",
            99 to "未知(99)",
        )
        for ((code, label) in cases) {
            val entry = QAuxvFriendEntry(1L, "x", null, null, code)
            assertThat(entry.statusLabel).isEqualTo(label)
        }
    }
}