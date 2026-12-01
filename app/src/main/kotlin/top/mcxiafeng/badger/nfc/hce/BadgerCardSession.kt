package top.mcxiafeng.badger.nfc.hce

import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned
import java.util.UUID

internal class BadgerCardSession(
    private val enabled: () -> Boolean,
    private val accepting: () -> Boolean,
    private val readProfile: () -> ByteArray?,
    private val readNdef: () -> Type4Ndef.ReadableFile?,
    private val receive: (UUID, ByteArray) -> Int,
    private val endpointId: UUID,
    private val privateEnabled: () -> Boolean = enabled,
) {
    private enum class Application { PRIVATE, NDEF }

    private var selected: Application? = null
    private var capabilityQueried = false
    private var ndefFile: Type4Ndef.ReadableFile? = null
    private var file: ByteArray? = null

    fun process(command: ByteArray): ByteArray {
        if (command.size < 4) return BadgerProtocol.status(BadgerProtocol.WRONG_LENGTH)
        if (command[0].unsigned() == 0 && command[1].unsigned() == BadgerProtocol.SELECT && command[2].unsigned() == 4) {
            return BadgerProtocol.status(selectApplication(command))
        }
        if (!enabled()) return BadgerProtocol.status(BadgerProtocol.CONDITIONS)
        return when (selected) {
            Application.PRIVATE -> if (privateEnabled()) processPrivate(command) else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
            Application.NDEF -> if (ndefFile?.isCurrent?.invoke() == true) processNdef(command) else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
            null -> BadgerProtocol.status(BadgerProtocol.NOT_FOUND)
        }
    }

    fun responseValidator(): (() -> Boolean)? = if (selected == Application.NDEF) ndefFile?.isCurrent else null

    private fun selectApplication(command: ByteArray): Int {
        selected = null
        capabilityQueried = false
        file = null
        ndefFile = null
        if (command[3].unsigned() != 0) return BadgerProtocol.WRONG_PARAMETERS
        if (command.size <= BadgerProtocol.HEADER_BYTES) return BadgerProtocol.WRONG_LENGTH
        val end = BadgerProtocol.HEADER_BYTES + command[4].unsigned()
        if (command.size != end && (command.size != end + 1 || command.last().unsigned() != 0)) {
            return BadgerProtocol.WRONG_LENGTH
        }
        if (!enabled()) return BadgerProtocol.NOT_FOUND
        val aid = command.copyOfRange(BadgerProtocol.HEADER_BYTES, end)
        selected = when {
            aid.contentEquals(PRIVATE_AID) && privateEnabled() -> Application.PRIVATE
            aid.contentEquals(NDEF_AID) -> {
                ndefFile = readNdef() ?: return BadgerProtocol.NOT_FOUND
                Application.NDEF
            }
            else -> return BadgerProtocol.NOT_FOUND
        }
        return BadgerProtocol.OK
    }

    private fun processPrivate(command: ByteArray): ByteArray {
        val validation = BadgerProtocol.validatePrivate(command)
        if (validation != BadgerProtocol.OK) return BadgerProtocol.status(validation)
        val result = when (command[1].unsigned()) {
            BadgerProtocol.GET_CAPABILITIES -> {
                capabilityQueried = true
                BadgerProtocol.capabilities(readProfile() != null, accepting(), endpointId)
            }
            BadgerProtocol.GET_PROFILE -> readProfile()
            else -> return BadgerProtocol.status(put(command))
        }
        return if (result == null) BadgerProtocol.status(BadgerProtocol.CONDITIONS)
        else result + BadgerProtocol.status(BadgerProtocol.OK)
    }

    private fun put(command: ByteArray): Int {
        if (!capabilityQueried) return BadgerProtocol.CONDITIONS
        val body = command.copyOfRange(BadgerProtocol.HEADER_BYTES + BadgerProtocol.EXCHANGE_ID_BYTES, command.size)
        return receive(BadgerProtocol.decodeId(command), body)
    }

    private fun processNdef(command: ByteArray): ByteArray {
        if (command[0].unsigned() != 0) return BadgerProtocol.status(BadgerProtocol.CLA_NOT_SUPPORTED)
        return when (command[1].unsigned()) {
            BadgerProtocol.SELECT -> BadgerProtocol.status(selectFile(command))
            Type4Ndef.READ_BINARY -> readBinary(command)
            else -> BadgerProtocol.status(BadgerProtocol.INS_NOT_SUPPORTED)
        }
    }

    private fun selectFile(command: ByteArray): Int {
        file = null
        if (command[2].unsigned() != 0 || command[3].unsigned() != 0x0C) return BadgerProtocol.WRONG_PARAMETERS
        if (command.size != 7 || command[4].unsigned() != 2) return BadgerProtocol.WRONG_LENGTH
        file = when (BadgerProtocol.u16(command, 5)) {
            Type4Ndef.CC_FILE_ID -> ndefFile?.capabilityContainer()
            Type4Ndef.NDEF_FILE_ID -> ndefFile?.bytes
            else -> null
        }
        return if (file == null) BadgerProtocol.NOT_FOUND else BadgerProtocol.OK
    }

    private fun readBinary(command: ByteArray): ByteArray {
        if (command.size != BadgerProtocol.HEADER_BYTES) return BadgerProtocol.status(BadgerProtocol.WRONG_LENGTH)
        val contents = file ?: return BadgerProtocol.status(BadgerProtocol.CONDITIONS)
        val offset = BadgerProtocol.u16(command, 2)
        if (offset >= contents.size) return BadgerProtocol.status(BadgerProtocol.WRONG_OFFSET)
        val requested = command[4].unsigned().takeIf { it != 0 } ?: BadgerProtocol.MAX_SHORT_RESPONSE
        val end = minOf(contents.size, offset + requested, offset + Type4Ndef.MAX_READ_BYTES)
        return contents.copyOfRange(offset, end) + BadgerProtocol.status(BadgerProtocol.OK)
    }

    private companion object {
        fun aidBytes(aid: String) = BadgerProtocol.selectAid(aid).let {
            it.copyOfRange(BadgerProtocol.HEADER_BYTES, it.lastIndex)
        }
        val PRIVATE_AID = aidBytes(BadgerProtocol.AID)
        val NDEF_AID = aidBytes(Type4Ndef.AID)
    }
}
